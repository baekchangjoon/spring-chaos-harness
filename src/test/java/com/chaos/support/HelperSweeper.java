package com.chaos.support;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.testcontainers.DockerClientFactory;

/**
 * 도구가 띄운 보조 컨테이너 정리(2단계 설계 6.3, REQ-073). 라벨·네트워크 모드로 대상을 한정한다 — 무차별 정리 금지.
 * 이미 없는 컨테이너는 무시한다(Testcontainers 정리와 겹쳐도 무해).
 */
public final class HelperSweeper {

    private HelperSweeper() {
    }

    /**
     * @param stackId           chaos.stack 라벨 값
     * @param stackContainerIds 이 스택 컨테이너의 전체 ID(이 netns 에 붙은 tc 보조 컨테이너를 찾는다)
     * @param tcImage           Pumba tc 보조 이미지(태그·다이제스트 무시하고 저장소 이름으로 비교). null 이면 생략
     *
     * <p>Pumba stress 보조 컨테이너는 test-run 라벨을 붙일 수 없다. Pumba 가 붙이는 두 라벨
     * (com.gaiaadm.pumba.kind=stress, com.gaiaadm.pumba.target=&lt;대상 ID&gt;)로 대상이 이 스택 컨테이너인 것만 지운다(REQ-153).
     */
    public static void sweep(String stackId, Collection<String> stackContainerIds, String tcImage) {
        DockerClient c = DockerClientFactory.instance().client();
        List<Container> labeled = c.listContainersCmd().withShowAll(true)
                .withLabelFilter(java.util.Map.of("chaos.stack", stackId)).exec();
        List<String> ids = new ArrayList<>(labeled.stream().map(Container::getId).toList());
        if (tcImage != null && !stackContainerIds.isEmpty()) {
            ids.addAll(tcHelpers(c, stackContainerIds, tcImage));
        }
        for (String target : stackContainerIds) {
            ids.addAll(stressHelpers(c, target));
        }
        removeAll(ids, x -> remove(c, x));
    }

    /** Pumba stress 보조 컨테이너(대상 = targetId). Pumba 1.6.0 이 붙이는 라벨이다(3단계 Task 1 확인 기록). */
    private static List<String> stressHelpers(DockerClient c, String targetId) {
        return c.listContainersCmd().withShowAll(true)
                .withLabelFilter(stressLabels(targetId)).exec()
                .stream().map(Container::getId).toList();
    }

    /** 대상이 targetId 인 Pumba stress 보조 컨테이너의 라벨 필터. */
    static Map<String, String> stressLabels(String targetId) {
        return Map.of(STRESS_KIND_LABEL, "stress", STRESS_TARGET_LABEL, targetId);
    }

    static final String STRESS_KIND_LABEL = "com.gaiaadm.pumba.kind";
    static final String STRESS_TARGET_LABEL = "com.gaiaadm.pumba.target";

    private static List<String> tcHelpers(DockerClient c, Collection<String> stackContainerIds, String tcImage) {
        List<String> ids = new ArrayList<>();
        Set<String> modes = stackContainerIds.stream().map(id -> "container:" + id).collect(Collectors.toSet());
        String repo = repo(tcImage);
        for (Container x : c.listContainersCmd().withShowAll(true).exec()) {
            String mode = x.getHostConfig() == null ? null : x.getHostConfig().getNetworkMode();
            if (mode != null && modes.contains(mode) && repo.equals(repo(x.getImage()))) {
                ids.add(x.getId());
            }
        }
        return ids;
    }

    /**
     * JVM 종료 훅 본문: 이 실행(test-run=runId)의 chaos.helper 컨테이너와, 대상이 이 실행의 컨테이너인 Pumba stress 보조
     * 컨테이너를 지운다. Docker 가 없으면 아무것도 안 한다.
     */
    public static void sweepRunHelpers(String runId) {
        try {
            DockerClient c = DockerClientFactory.instance().client();
            List<String> ids = runHelperIds(runId, labels -> c.listContainersCmd().withShowAll(true)
                    .withLabelFilter(labels).exec().stream().map(Container::getId).toList());
            removeAll(ids, x -> remove(c, x));
        } catch (RuntimeException | Error e) {
            // Docker 미가용 등: 종료 경로를 막지 않는다. 남은 것은 누수 게이트가 검출한다
        }
    }

    /**
     * 종료 훅이 지울 컨테이너 ID. byLabels 는 라벨 필터(모두 일치)로 컨테이너 ID 를 돌려준다(테스트 이음매).
     */
    static List<String> runHelperIds(String runId, Function<Map<String, String>, List<String>> byLabels) {
        List<String> ids = new ArrayList<>(byLabels.apply(Map.of("test-run", runId, "chaos.helper", "true")));
        // Pumba stress 보조 컨테이너는 test-run 라벨이 없다 — 대상이 이 실행의 컨테이너인 것만 지운다(sweep 과 같은 규칙, REQ-153)
        for (String target : byLabels.apply(Map.of("test-run", runId))) {
            ids.addAll(byLabels.apply(stressLabels(target)));
        }
        return ids.stream().distinct().toList();
    }

    /** 태그·다이제스트를 뗀 저장소 이름. */
    static String repo(String image) {
        if (image == null) {
            return "";
        }
        String s = image;
        int at = s.indexOf('@');
        if (at >= 0) {
            s = s.substring(0, at);
        }
        int slash = s.lastIndexOf('/');
        int colon = s.lastIndexOf(':');
        return colon > slash ? s.substring(0, colon) : s;
    }

    private static void remove(DockerClient c, String id) {
        c.removeContainerCmd(id).withForce(true).withRemoveVolumes(true).exec();
    }

    /**
     * ids 를 차례로 지운다. 이미 없는 컨테이너와 이미 지워지는 중인 컨테이너(409 "removal ... already in progress")는
     * 건너뛴다. 그 밖의 실패는 나머지를 다 지운 뒤 첫 실패를 던진다(묻지 않는다).
     */
    static void removeAll(List<String> ids, Consumer<String> remover) {
        RuntimeException first = null;
        for (String id : ids) {
            try {
                remover.accept(id);
            } catch (NotFoundException e) {
                // 이미 없음
            } catch (ConflictException e) {
                if (!isRemovalInProgress(e)) {
                    first = keepFirst(first, e);
                }
            } catch (RuntimeException e) {
                first = keepFirst(first, e);
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private static boolean isRemovalInProgress(ConflictException e) {
        String m = e.getMessage();
        return m != null && m.contains("already in progress");
    }

    private static RuntimeException keepFirst(RuntimeException first, RuntimeException e) {
        if (first == null) {
            return e;
        }
        first.addSuppressed(e);
        return first;
    }
}

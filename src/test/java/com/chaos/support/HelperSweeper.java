package com.chaos.support;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import java.util.Collection;
import java.util.List;
import java.util.Set;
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
     */
    public static void sweep(String stackId, Collection<String> stackContainerIds, String tcImage) {
        DockerClient c = DockerClientFactory.instance().client();
        List<Container> labeled = c.listContainersCmd().withShowAll(true)
                .withLabelFilter(java.util.Map.of("chaos.stack", stackId)).exec();
        labeled.forEach(x -> remove(c, x.getId()));
        if (tcImage == null || stackContainerIds.isEmpty()) {
            return;
        }
        Set<String> modes = stackContainerIds.stream().map(id -> "container:" + id).collect(Collectors.toSet());
        String repo = repo(tcImage);
        for (Container x : c.listContainersCmd().withShowAll(true).exec()) {
            String mode = x.getHostConfig() == null ? null : x.getHostConfig().getNetworkMode();
            if (mode != null && modes.contains(mode) && repo.equals(repo(x.getImage()))) {
                remove(c, x.getId());
            }
        }
    }

    /** JVM 종료 훅 본문: 이 실행(test-run=runId)의 chaos.helper 컨테이너를 지운다. Docker 가 없으면 아무것도 안 한다. */
    public static void sweepRunHelpers(String runId) {
        try {
            DockerClient c = DockerClientFactory.instance().client();
            c.listContainersCmd().withShowAll(true)
                    .withLabelFilter(java.util.Map.of("test-run", runId, "chaos.helper", "true")).exec()
                    .forEach(x -> remove(c, x.getId()));
        } catch (RuntimeException | Error e) {
            // Docker 미가용 등: 종료 경로를 막지 않는다. 남은 것은 누수 게이트가 검출한다
        }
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
        try {
            c.removeContainerCmd(id).withForce(true).withRemoveVolumes(true).exec();
        } catch (NotFoundException e) {
            // 이미 없음
        }
    }
}

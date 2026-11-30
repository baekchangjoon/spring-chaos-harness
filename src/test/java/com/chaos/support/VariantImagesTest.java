package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class VariantImagesTest {

    @Test
    @DisplayName("REQ-068: 변형 이미지 이름은 저장소 부분에만 -<variant> 를 붙인다")
    void resolve() {
        assertThat(VariantImages.resolve("chaos-petclinic:local", "cm4sb")).isEqualTo("chaos-petclinic-cm4sb:local");
        assertThat(VariantImages.resolve("ghcr.io/x/app:1.2", "cbjvm")).isEqualTo("ghcr.io/x/app-cbjvm:1.2");
        assertThat(VariantImages.resolve("localhost:5000/app", "v")).isEqualTo("localhost:5000/app-v");
        assertThat(VariantImages.resolve("app", "v")).isEqualTo("app-v");
    }
}

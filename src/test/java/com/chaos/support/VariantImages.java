package com.chaos.support;

/** 변형 이미지 이름 해석(2단계 설계 6.5): 기본 이미지의 저장소 이름 뒤에 -&lt;variant&gt; 를 붙인다. */
public final class VariantImages {

    private VariantImages() {
    }

    public static String resolve(String baseImage, String variant) {
        int slash = baseImage.lastIndexOf('/');
        int colon = baseImage.lastIndexOf(':');
        boolean hasTag = colon > slash;
        String repo = hasTag ? baseImage.substring(0, colon) : baseImage;
        String tag = hasTag ? baseImage.substring(colon) : "";
        return repo + "-" + variant + tag;
    }
}

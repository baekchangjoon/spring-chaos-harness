package com.chaos.config;

import java.util.Map;

/** 주입기가 서비스 컨테이너에 기여하는 것: 변형 이미지 이름(nullable)과 env(치환 전 원문). */
public record ServiceContribution(String imageVariant, Map<String, String> env) {
}

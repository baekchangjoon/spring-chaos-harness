package com.chaos.config;

import java.nio.file.Path;

/** 설정 오류. 메시지에 설정 파일 경로·YAML 경로·기대값을 담는다(REQ-018/019). */
public class ConfigException extends RuntimeException {

    private final transient Path file;
    private final String yamlPath;
    private final String detail;

    public ConfigException(Path file, String yamlPath, String message) {
        super((file == null ? "" : file + ": ") + (yamlPath == null || yamlPath.isEmpty() ? "" : yamlPath + ": ") + message);
        this.file = file;
        this.yamlPath = yamlPath;
        this.detail = message;
    }

    public Path file() {
        return file;
    }

    public String yamlPath() {
        return yamlPath;
    }

    /** 파일·경로 접두 없는 메시지 본문. */
    public String detail() {
        return detail;
    }
}

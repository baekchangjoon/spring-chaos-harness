package com.chaos.config;

/** Gradle validateChaosConfig 진입점. 설정이 잘못되면 exit 2(REQ-021). */
public final class ConfigCli {

    private ConfigCli() {
    }

    public static void main(String[] args) {
        try {
            HarnessConfig cfg = ConfigLoader.loadDefault();
            System.out.println("chaos config OK: " + cfg.file());
            System.out.println("  targets: " + cfg.targets().stream().map(TargetConfig::name).toList());
            System.out.println("  injectors: " + cfg.injectors().keySet());
            System.out.println("  runs: " + cfg.runs().size());
        } catch (ConfigException e) {
            System.err.println("chaos config INVALID: " + e.getMessage());
            System.exit(2);
        }
    }
}

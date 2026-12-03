package com.aistudio;

import java.time.ZoneOffset;
import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class AiStudioApplication {

    public static void main(String[] args) {
        // 서버 내부 시간은 UTC로 고정한다 (AGENTS: UTC 저장)
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
        if (isAdminCommand(args)) {
            ConfigurableApplicationContext context = adminCli().run(args);
            System.exit(SpringApplication.exit(context));
        }
        if (isWorkerCommand(args)) {
            ConfigurableApplicationContext context = workerCli().run(args);
            System.exit(SpringApplication.exit(context));
        }
        if (isRollbackCommand(args)) {
            ConfigurableApplicationContext context = rollbackCli().run(args);
            System.exit(SpringApplication.exit(context));
        }
        SpringApplication.run(AiStudioApplication.class, args);
    }

    static boolean isRollbackCommand(String[] args) {
        return args.length > 0 && "rollback".equals(args[0]);
    }

    /** Rollback tool (V2-05B 25-5): no web server and never the executor pool, whatever is configured. */
    public static SpringApplicationBuilder rollbackCli() {
        return new SpringApplicationBuilder(AiStudioApplication.class)
                .web(WebApplicationType.NONE)
                .properties("spring.main.banner-mode=off")
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("rollbackCli",
                                java.util.Map.of("ai-studio.production.executor.auto-start", "false",
                                        "ai-studio.cli.rollback", "true"))));
    }

    static boolean isWorkerCommand(String[] args) {
        return args.length > 0 && "worker".equals(args[0]);
    }

    /** User-run Worker CLI (V2-05): no web server, one step per invocation, then exit. */
    public static SpringApplicationBuilder workerCli() {
        return new SpringApplicationBuilder(AiStudioApplication.class)
                .web(WebApplicationType.NONE)
                .properties("ai-studio.cli.worker=true", "spring.main.banner-mode=off")
                // highest precedence: a Worker command never starts the unattended executor pool
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("workerCli",
                                java.util.Map.of("ai-studio.production.executor.auto-start", "false",
                                        "ai-studio.cli.worker", "true"))));
    }

    static boolean isAdminCommand(String[] args) {
        return args.length > 0 && "admin".equals(args[0]);
    }

    /** 관리자 CLI 애플리케이션: 웹 서버 없이(WebApplicationType.NONE) 실행 후 종료 코드 반환 (ADR-031). */
    public static SpringApplicationBuilder adminCli() {
        return new SpringApplicationBuilder(AiStudioApplication.class)
                .web(WebApplicationType.NONE)
                .properties("ai-studio.cli.admin=true", "spring.main.banner-mode=off");
    }
}

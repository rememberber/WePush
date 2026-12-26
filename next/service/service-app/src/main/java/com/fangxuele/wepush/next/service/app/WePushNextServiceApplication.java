package com.fangxuele.wepush.next.service.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
@EnableScheduling
public class WePushNextServiceApplication {
    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(WePushNextServiceApplication.class, args);
        if (PortableStdinControl.enabled(System.getenv(PortableStdinControl.ENV_FLAG),
                context.getEnvironment().getProperty("wepush.mode"))) {
            // Keep main alive until completion of the virtual thread's graceful context close.
            // Other Service launch modes retain the normal Spring/JVM shutdown hooks.
            Thread watcher = Thread.ofVirtual().name("wepush-portable-control").start(() ->
                    PortableStdinControl.awaitShutdown(System.in, () -> {
                        context.close();
                        System.out.println("Portable stdin control: graceful shutdown complete");
                    }));
            try {
                watcher.join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                context.close();
            }
        }
    }
}

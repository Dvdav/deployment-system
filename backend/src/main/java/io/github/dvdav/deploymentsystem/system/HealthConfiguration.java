package io.github.dvdav.deploymentsystem.system;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class HealthConfiguration {

    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor readinessExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("readiness-");
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(0);
        return executor;
    }
}

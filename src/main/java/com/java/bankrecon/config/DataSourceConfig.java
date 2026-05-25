package com.java.bankrecon.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * Application-level beans.
 * DataSource and JdbcTemplate are auto-configured from spring.datasource.* properties.
 * Flyway is auto-configured from spring.flyway.* properties.
 */
@Configuration
public class DataSourceConfig {

    /**
     * RestTemplate for DjangoReconciliationClient (fallback writeback calls).
     */
    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }
}


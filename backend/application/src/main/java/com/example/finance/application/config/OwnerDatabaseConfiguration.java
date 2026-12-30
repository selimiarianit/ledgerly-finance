package com.example.finance.application.config;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class OwnerDatabaseConfiguration {
    @Bean
    @Qualifier("ownerJdbcTemplate")
    JdbcTemplate ownerJdbcTemplate(
        @Value("${spring.flyway.url}") String url,
        @Value("${spring.flyway.user}") String username,
        @Value("${spring.flyway.password}") String password
    ) {
        DataSource ownerDataSource = DataSourceBuilder.create()
            .url(url)
            .username(username)
            .password(password)
            .driverClassName("org.postgresql.Driver")
            .build();
        return new JdbcTemplate(ownerDataSource);
    }
}

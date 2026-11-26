package com.shadowbase.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.sql.DataSource;

@Configuration
public class AppConfig {

    /** Connection pool to the "production" database (read schema/data, demo writes). */
    @Bean(destroyMethod = "close")
    public HikariDataSource prodDataSource(AppProperties props) {
        HikariConfig c = new HikariConfig();
        c.setPoolName("prod-pool");
        c.setJdbcUrl(props.prod().url());
        c.setUsername(props.prod().username());
        c.setPassword(props.prod().password());
        c.setMaximumPoolSize(4);
        c.setConnectionTimeout(5000);
        c.setInitializationFailTimeout(-1); // app starts even if prod DB is not up yet
        return new HikariDataSource(c);
    }

    @Bean
    public JdbcTemplate prodJdbcTemplate(@Qualifier("prodDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    public WebMvcConfigurer corsConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                registry.addMapping("/api/**")
                        .allowedOrigins("http://localhost:5173", "http://127.0.0.1:5173")
                        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS");
            }
        };
    }
}

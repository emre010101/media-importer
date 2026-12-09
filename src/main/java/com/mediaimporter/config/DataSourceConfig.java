package com.mediaimporter.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class DataSourceConfig {

    @Bean(destroyMethod = "close")
    public DataSource dataSource(AppProperties properties) throws IOException {
        Path databasePath = properties.databasePath().toAbsolutePath().normalize();
        Path parent = databasePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("media-importer-sqlite");
        config.setDriverClassName("org.sqlite.JDBC");
        config.setJdbcUrl(sqliteUrl(databasePath));
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(10_000);
        config.setValidationTimeout(3_000);
        config.setIdleTimeout(60_000);
        config.setMaxLifetime(30 * 60_000L);
        config.setConnectionTestQuery("SELECT 1");
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }

    static String sqliteUrl(Path databasePath) {
        return "jdbc:sqlite:" + databasePath
                + "?busy_timeout=5000"
                + "&foreign_keys=ON"
                + "&journal_mode=WAL"
                + "&synchronous=NORMAL";
    }
}

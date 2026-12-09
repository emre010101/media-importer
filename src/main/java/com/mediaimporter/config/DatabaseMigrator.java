package com.mediaimporter.config;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/**
 * Runs Flyway explicitly so migration ordering is deterministic and does not
 * depend on which Boot auto-configuration modules are present in the runtime
 * image. Flyway 12 contains built-in SQLite support.
 */
@Component
public class DatabaseMigrator {

    private static final Logger log = LoggerFactory.getLogger(DatabaseMigrator.class);

    private final DataSource dataSource;

    public DatabaseMigrator(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @PostConstruct
    void migrate() {
        var result = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .table("schema_history")
                .baselineOnMigrate(false)
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .load()
                .migrate();
        log.info("Database schema is at version {} ({} migration(s) applied)",
                result.targetSchemaVersion == null ? "unknown" : result.targetSchemaVersion,
                result.migrationsExecuted);
    }
}

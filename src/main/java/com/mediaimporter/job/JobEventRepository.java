package com.mediaimporter.job;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public class JobEventRepository {

    private final JdbcClient jdbc;

    public JobEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void append(String jobId, JobStatus from, JobStatus to, String reason, Instant now) {
        jdbc.sql("""
                        INSERT INTO job_events (job_id, from_status, to_status, reason, created_at)
                        VALUES (:jobId, :fromStatus, :toStatus, :reason, :createdAt)
                        """)
                .param("jobId", jobId)
                .param("fromStatus", from == null ? null : from.name())
                .param("toStatus", to.name())
                .param("reason", reason)
                .param("createdAt", now.toString())
                .update();
    }

    public List<JobEvent> findByJobId(String jobId) {
        return jdbc.sql("""
                        SELECT id, job_id, from_status, to_status, reason, created_at
                        FROM job_events WHERE job_id = :jobId ORDER BY id
                        """)
                .param("jobId", jobId)
                .query((rs, rowNum) -> new JobEvent(
                        rs.getLong("id"),
                        rs.getString("job_id"),
                        rs.getString("from_status") == null ? null : JobStatus.valueOf(rs.getString("from_status")),
                        JobStatus.valueOf(rs.getString("to_status")),
                        rs.getString("reason"),
                        Instant.parse(rs.getString("created_at"))))
                .list();
    }
}

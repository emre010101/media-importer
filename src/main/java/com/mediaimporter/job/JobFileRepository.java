package com.mediaimporter.job;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public class JobFileRepository {

    private final JdbcClient jdbc;

    public JobFileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void replaceAll(String jobId, List<JobFileInfo> files) {
        jdbc.sql("DELETE FROM job_files WHERE job_id = :jobId")
                .param("jobId", jobId)
                .update();
        for (JobFileInfo file : files) {
            jdbc.sql("""
                            INSERT INTO job_files (job_id, file_index, path, size, bytes_completed, wanted, video)
                            VALUES (:jobId, :fileIndex, :path, :size, :bytesCompleted, :wanted, :video)
                            """)
                    .param("jobId", jobId)
                    .param("fileIndex", file.fileIndex())
                    .param("path", file.path())
                    .param("size", file.size())
                    .param("bytesCompleted", file.bytesCompleted())
                    .param("wanted", file.wanted() ? 1 : 0)
                    .param("video", file.video() ? 1 : 0)
                    .update();
        }
    }

    public List<JobFileInfo> findByJobId(String jobId) {
        return jdbc.sql("""
                        SELECT job_id, file_index, path, size, bytes_completed, wanted, video
                        FROM job_files WHERE job_id = :jobId ORDER BY file_index
                        """)
                .param("jobId", jobId)
                .query((rs, rowNum) -> new JobFileInfo(
                        rs.getString("job_id"),
                        rs.getInt("file_index"),
                        rs.getString("path"),
                        rs.getLong("size"),
                        rs.getLong("bytes_completed"),
                        rs.getInt("wanted") != 0,
                        rs.getInt("video") != 0))
                .list();
    }

    public Optional<JobFileInfo> findSelected(String jobId, int fileIndex) {
        return findByJobId(jobId).stream()
                .filter(file -> file.fileIndex() == fileIndex)
                .findFirst();
    }
}

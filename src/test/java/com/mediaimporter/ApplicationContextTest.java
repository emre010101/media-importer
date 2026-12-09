package com.mediaimporter;

import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.system.SystemStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "app.scheduler.enabled=false",
                "app.transmission.configure-session=false",
                "spring.main.banner-mode=off",
                "logging.level.root=WARN"
        })
class ApplicationContextTest {

    @TempDir
    static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        Path media = temp.resolve("media");
        registry.add("app.database-path", () -> temp.resolve("db/app.db").toString());
        registry.add("app.media.root", () -> media.toString());
        registry.add("app.media.incomplete-dir", () -> media.resolve("downloads/incomplete").toString());
        registry.add("app.media.completed-dir", () -> media.resolve("downloads/completed").toString());
        registry.add("app.media.movies-dir", () -> media.resolve("movies").toString());
    }

    @Autowired
    private JobService jobs;

    @Autowired
    private SystemStatusService status;

    @Test
    void startsTheFullApplicationAndPersistsAJob() {
        Job job = jobs.create("magnet:?xt=urn:btih:" + "c".repeat(40), "The Matrix", 1999);

        assertEquals(JobStatus.QUEUED, job.status());
        assertEquals(1999, job.resolvedYear());
        assertTrue(job.sourceRedacted().contains("c".repeat(40)));
        assertEquals(1, jobs.list(null, null, 0, 20).totalElements());
        assertEquals(1, jobs.events(job.id()).size());
        assertEquals("DEGRADED", status.status().status());

        Job paused = jobs.pause(job.id());
        assertEquals(JobStatus.PAUSED, paused.status());
        Job resumed = jobs.resume(job.id());
        assertEquals(JobStatus.QUEUED, resumed.status());
    }
}

package com.mediaimporter.catalog;

import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class CatalogBackfill implements ApplicationRunner {
    private final JobRepository jobs;
    private final CatalogService catalog;

    CatalogBackfill(JobRepository jobs, CatalogService catalog) {
        this.jobs = jobs;
        this.catalog = catalog;
    }

    @Override
    public void run(ApplicationArguments args) {
        String cursor = "";
        List<Job> batch;
        while (!(batch = jobs.unlinkedCompletedAfter(cursor, 100)).isEmpty()) {
            for (Job job : batch) catalog.linkCompleted(job);
            cursor = batch.getLast().id();
        }
    }
}

package com.mediaimporter.api;

import com.mediaimporter.common.PageResponse;
import com.mediaimporter.imports.MovieLibraryService;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobService;
import com.mediaimporter.media.MediaType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/jobs")
@Validated
public class JobController {

    private final JobService jobs;
    private final MovieLibraryService movies;

    public JobController(JobService jobs, MovieLibraryService movies) {
        this.jobs = jobs;
        this.movies = movies;
    }

    @PostMapping
    @Operation(summary = "Queue a magnet link or HTTP(S) torrent URL")
    @ApiResponse(responseCode = "202", description = "Job accepted and queued")
    public ResponseEntity<JobResponse> create(@Valid @RequestBody CreateJobRequest request) {
        Job job = jobs.create(request.source(), request.title(), request.year(), request.mediaType());
        return accepted(job);
    }

    @GetMapping
    public PageResponse<JobResponse> list(
            @RequestParam(required = false) @Size(max = 160) String status,
            @RequestParam(required = false) @Size(max = 200) String q,
            @RequestParam(required = false) Boolean movieDeleted,
            @RequestParam(required = false) MediaType mediaType,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        PageResponse<Job> result = jobs.list(jobs.parseStatuses(status), q, movieDeleted, mediaType, page, size);
        List<JobResponse> content = result.content().stream().map(JobResponse::from).toList();
        return new PageResponse<>(content, result.page(), result.size(),
                result.totalElements(), result.totalPages());
    }

    @GetMapping("/{id}")
    public JobResponse get(@PathVariable String id) {
        return JobResponse.from(jobs.get(id));
    }

    @GetMapping("/{id}/movie")
    @Operation(summary = "Preview the completed imports that share the movie file")
    public MovieDeletionPreview previewMovieDeletion(@PathVariable String id) {
        return new MovieDeletionPreview(movies.previewDeletion(id));
    }

    @DeleteMapping("/{id}/movie")
    @Operation(summary = "Delete the imported movie and retain all confirmed torrent sources")
    public JobResponse deleteMovie(@PathVariable String id,
                                   @RequestParam(defaultValue = "1") @Min(1) int expectedJobs) {
        return JobResponse.from(movies.deleteMovie(id, expectedJobs));
    }

    public record MovieDeletionPreview(List<String> jobIds) {
    }

    @PostMapping("/{id}/redownload")
    @Operation(summary = "Queue a new download from the saved source of a deleted movie")
    @ApiResponse(responseCode = "202", description = "New job accepted and queued")
    public ResponseEntity<JobResponse> redownload(@PathVariable String id) {
        return accepted(jobs.queueAgain(jobs.get(id)));
    }

    @GetMapping("/{id}/events")
    public List<JobEventResponse> events(@PathVariable String id) {
        return jobs.events(id).stream().map(JobEventResponse::from).toList();
    }

    @GetMapping("/{id}/files")
    public List<JobFileResponse> files(@PathVariable String id) {
        return jobs.files(id).stream().map(JobFileResponse::from).toList();
    }

    @PostMapping("/{id}/pause")
    public JobResponse pause(@PathVariable String id) {
        return JobResponse.from(jobs.pause(id));
    }

    @PostMapping("/{id}/resume")
    public JobResponse resume(@PathVariable String id) {
        return JobResponse.from(jobs.resume(id));
    }

    @PostMapping("/{id}/retry")
    public JobResponse retry(@PathVariable String id) {
        return JobResponse.from(jobs.retry(id));
    }

    @PostMapping("/{id}/cancel")
    public JobResponse cancel(
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean deleteFiles
    ) {
        return JobResponse.from(jobs.cancel(id, deleteFiles));
    }

    @PostMapping("/{id}/resolve")
    public JobResponse resolve(
            @PathVariable String id,
            @Valid @RequestBody ResolveJobRequest request
    ) {
        Job job = jobs.resolve(id, request.title(), request.year(), request.fileIndex());
        return JobResponse.from(job);
    }

    @PostMapping("/{id}/import")
    @Operation(summary = "Request an explicit import for a verified job")
    @ApiResponse(responseCode = "202", description = "Import accepted")
    public ResponseEntity<JobResponse> importNow(@PathVariable String id) {
        Job job = jobs.requestImport(id);
        return ResponseEntity.accepted().body(JobResponse.from(job));
    }

    private static ResponseEntity<JobResponse> accepted(Job job) {
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/jobs/" + job.id()))
                .body(JobResponse.from(job));
    }
}

package com.mediaimporter.api;

import com.mediaimporter.media.MediaType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateJobRequest(
        @NotBlank(message = "source is required")
        @Size(max = 16384, message = "source is too long")
        String source,
        @Size(max = 150, message = "title must be 150 characters or fewer")
        String title,
        @Min(value = 1888, message = "year must be between 1888 and 2100")
        @Max(value = 2100, message = "year must be between 1888 and 2100")
        Integer year,
        MediaType mediaType
) {
}

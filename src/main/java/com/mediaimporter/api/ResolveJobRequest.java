package com.mediaimporter.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record ResolveJobRequest(
        @Size(max = 150, message = "title must be 150 characters or fewer")
        String title,
        @Min(value = 1888, message = "year must be between 1888 and 2100")
        @Max(value = 2100, message = "year must be between 1888 and 2100")
        Integer year,
        @Min(value = 0, message = "fileIndex must not be negative")
        Integer fileIndex
) {
}

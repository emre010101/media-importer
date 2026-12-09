package com.mediaimporter.api;

import com.mediaimporter.system.SystemStatusService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/status")
public class StatusController {

    private final SystemStatusService statusService;

    public StatusController(SystemStatusService statusService) {
        this.statusService = statusService;
    }

    @GetMapping
    public SystemStatusService.SystemStatus status() {
        return statusService.status();
    }
}

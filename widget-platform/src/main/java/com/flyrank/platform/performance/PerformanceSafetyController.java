package com.flyrank.platform.performance;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("performance")
public class PerformanceSafetyController {

    private final PerformanceSafetyStatus safetyStatus;

    public PerformanceSafetyController(PerformanceSafetyStatus safetyStatus) {
        this.safetyStatus = safetyStatus;
    }

    @GetMapping("/internal/performance/safety")
    public ResponseEntity<PerformanceSafetyStatus.Report> safety() {
        PerformanceSafetyStatus.Report report = safetyStatus.report();
        return report == null
                ? ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
                : ResponseEntity.ok(report);
    }
}

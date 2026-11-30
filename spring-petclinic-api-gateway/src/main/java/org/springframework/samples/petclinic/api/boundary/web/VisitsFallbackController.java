package org.springframework.samples.petclinic.api.boundary.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Answer for the visits route while visits-service is failing or its circuit breaker is open.
 * It accepts every method, unlike the chat fallback, so a failed read and a failed booking are
 * both answered. The header tells the UI to show its banner instead of the booking form.
 */
@RestController
public class VisitsFallbackController {

    public static final String DEGRADED_HEADER = "X-Petclinic-Degraded";

    @RequestMapping("/fallback/visits")
    public ResponseEntity<Map<String, Object>> visitsUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(DEGRADED_HEADER, "true")
            .body(Map.of(
                "error", "Visits are temporarily unavailable. Please try again in a moment.",
                "degraded", true));
    }
}

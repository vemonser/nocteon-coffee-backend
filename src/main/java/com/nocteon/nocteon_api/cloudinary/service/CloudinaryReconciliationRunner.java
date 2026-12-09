package com.nocteon.nocteon_api.cloudinary.service;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Manual, opt-in diagnostic entry point for Cloudinary orphan reconciliation.
 *
 * <p>Enabled only when {@code cloudinary.reconcile.enabled=true} is set (default
 * false). Runs once at startup, invokes {@link CloudinaryReconciliationService#runDiagnostic()},
 * and logs the report. It never deletes or modifies any Cloudinary asset or DB row.
 *
 * <p>Usage: {@code cloudinary.reconcile.enabled=true ./mvnw spring-boot:run}
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "cloudinary.reconcile.enabled", havingValue = "true")
public class CloudinaryReconciliationRunner implements CommandLineRunner {

    private final CloudinaryReconciliationService service;

    public CloudinaryReconciliationRunner(CloudinaryReconciliationService service) {
        this.service = service;
    }

    @Override
    public void run(String... args) {
        CloudinaryReconciliationService.ReconciliationReport report = service.runDiagnostic();
        if (!report.complete()) {
            log.error("Cloudinary reconciliation INCOMPLETE: {}", report.error());
            return;
        }
        log.info("Cloudinary reconciliation (dry-run): {} assets scanned, {} referenced, {} candidates (grace {}h).",
                report.totalAssetsScanned(), report.referencedPublicIdCount(),
                report.candidateCount(), report.gracePeriodHours());
        for (int i = 0; i < report.candidatePublicIds().size(); i++) {
            log.info("  CANDIDATE: {}  {}", report.candidatePublicIds().get(i),
                    report.candidateUrls().get(i));
        }
        log.info("No deletions performed. Review candidates manually before any cleanup.");
    }
}

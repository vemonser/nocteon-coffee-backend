package com.nocteon.nocteon_api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Rules that a compiler cannot express and a reviewer keeps missing.
 *
 * <p>Each one is a bug that shipped: a controller imported the Swagger
 * {@code @RequestBody} annotation (so Spring never bound the JSON), and the
 * dashboard gate was a single line in a filter chain that a new controller
 * could silently outgrow. A source scan is cheaper than an ArchUnit dependency
 * and runs in the same build.
 */
class ControllerSourceRulesTest {

    private static final Path MAIN = Path.of("src/main/java");

    @Test
    void noControllerImportsTheSwaggerRequestBodyAnnotation() throws IOException {
        List<Path> controllers;
        try (Stream<Path> files = Files.walk(MAIN)) {
            controllers = files
                    .filter(path -> path.toString().endsWith("Controller.java"))
                    .toList();
        }
        assertThat(controllers).as("the scan must find the controllers").isNotEmpty();

        for (Path controller : controllers) {
            assertThat(Files.readString(controller))
                    .as("%s must bind bodies with org.springframework.web.bind.annotation.RequestBody",
                            controller)
                    .doesNotContain("import io.swagger.v3.oas.annotations.parameters.RequestBody");
        }
    }

    @Test
    void theDashboardGateIsDeclaredInTheFilterChain() throws IOException {
        String config = Files.readString(MAIN.resolve(
                "com/nocteon/nocteon_api/auth/config/SecurityConfig.java"));

        assertThat(config)
                .as("every /api/dashboard route needs the staff gate")
                .contains(".requestMatchers(\"/api/dashboard/**\")")
                .contains(".hasAuthority(\"dashboard:read\")");
    }

    @Test
    void domainPackagesDoNotThrowBareRuntimeException() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(MAIN)) {
            files = walk
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> {
                        String value = path.toString();
                        return value.contains("/order/")
                                || value.contains("/cart/")
                                || value.contains("/payment/")
                                || value.contains("/promoCode/")
                                || value.contains("/shippingZone/");
                    })
                    .toList();
        }
        assertThat(files).isNotEmpty();

        for (Path file : files) {
            assertThat(Files.readString(file))
                    .as("%s must refuse with a BaseApiException, not a bare RuntimeException", file)
                    .doesNotContain("throw new RuntimeException(");
        }
    }
}

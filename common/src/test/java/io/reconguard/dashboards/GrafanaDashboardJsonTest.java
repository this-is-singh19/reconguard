package io.reconguard.dashboards;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class GrafanaDashboardJsonTest {

    private static Path dashboardsDir() {
        Path p = Path.of("grafana", "dashboards");
        if (!Files.isDirectory(p)) {
            p = Path.of("..", "grafana", "dashboards");
        }
        return p;
    }

    @Test
    void everyDashboardParsesHasUniquePanelIdsAndExemplarBucketTarget() throws IOException {
        ObjectMapper om = new ObjectMapper();
        List<Path> files;
        try (Stream<Path> s = Files.list(dashboardsDir())) {
            files = s.filter(f -> f.toString().endsWith(".json")).collect(Collectors.toList());
        }
        assertThat(files).hasSizeGreaterThanOrEqualTo(2);
        for (Path f : files) {
            JsonNode root = om.readTree(f.toFile());
            Set<Integer> ids = new HashSet<>();
            boolean exemplarBucket = false;
            for (JsonNode panel : root.path("panels")) {
                assertThat(ids.add(panel.path("id").asInt())).as("unique panel id in %s", f).isTrue();
                for (JsonNode t : panel.path("targets")) {
                    if (t.path("exemplar").asBoolean(false) && t.path("expr").asText().contains("_bucket")) {
                        exemplarBucket = true;
                    }
                }
            }
            assertThat(exemplarBucket).as("exemplar _bucket target in %s", f).isTrue();
        }
    }
}

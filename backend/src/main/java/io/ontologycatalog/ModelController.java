// Adapted from czhcc/agent-graph (f5472de), model management.
package io.ontologycatalog;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/models")
class ModelController {
  record Delete(Long expectedVersion) {}

  private final ModelCatalog models;
  private final OpenAiClient client;

  ModelController(ModelCatalog models, OpenAiClient client) {
    this.models = models;
    this.client = client;
  }

  @GetMapping
  List<ModelCatalog.View> list() {
    return models.list();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  ModelCatalog.View create(@RequestBody ModelCatalog.Edit request) {
    return models.save(null, request);
  }

  @PostMapping("/{id}")
  ModelCatalog.View update(@PathVariable UUID id, @RequestBody ModelCatalog.Edit request) {
    return models.save(id, request);
  }

  @PostMapping("/{id}/delete")
  Map<String, Boolean> delete(@PathVariable UUID id, @RequestBody Delete request) {
    models.delete(id, request.expectedVersion());
    return Map.of("deleted", true);
  }

  @PostMapping("/{id}/test")
  Map<String, Long> test(@PathVariable UUID id) {
    var selected = models.resolveForTest(id);
    long start = System.nanoTime();
    if (selected.profile().modelType() == ModelProfile.Type.EMBEDDING) {
      int dimensions = client.testEmbedding(selected);
      return Map.of(
          "elapsedMs",
          Duration.ofNanos(System.nanoTime() - start).toMillis(),
          "dimensions",
          (long) dimensions);
    }
    client.complete(selected, "Reply with OK only.", "ping");
    return Map.of("elapsedMs", Duration.ofNanos(System.nanoTime() - start).toMillis());
  }
}

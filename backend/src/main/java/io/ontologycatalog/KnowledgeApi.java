package io.ontologycatalog;

import static io.ontologycatalog.Connectors.*;
import static io.ontologycatalog.KnowledgeSources.Source;
import static io.ontologycatalog.SyncRepository.*;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge")
class KnowledgeApi {
  private final KnowledgeSources sources;
  private final SyncRepository sync;
  private final Connectors connectors;

  KnowledgeApi(KnowledgeSources sources, SyncRepository sync, Connectors connectors) {
    this.sources = sources;
    this.sync = sync;
    this.connectors = connectors;
  }

  @GetMapping("/sources")
  List<Source> list() {
    return sources.list();
  }

  @PostMapping("/sources")
  Source create(@RequestBody Source input) {
    return sources.save(null, input);
  }

  @PutMapping("/sources/{source}")
  Source edit(@PathVariable UUID source, @RequestBody Source input) {
    return sources.save(source, input);
  }

  @DeleteMapping("/sources/{source}")
  void delete(@PathVariable UUID source, @RequestParam long expected) {
    sources.delete(source, expected);
  }

  @PostMapping("/sources/{source}/preview")
  List<Item> preview(@PathVariable UUID source, @RequestBody List<Connectors.File> files) {
    return connectors.preview(sources.get(source), files);
  }

  @GetMapping("/runs")
  List<Run> runs() {
    return sync.list();
  }

  @GetMapping("/runs/{id}/errors")
  List<Outcome> errors(@PathVariable UUID id) {
    return sync.errors(id);
  }

  @PostMapping("/sources/{source}/runs")
  Run start(@PathVariable UUID source, @RequestParam long expected) {
    return sync.start(source, expected);
  }

  @PostMapping("/sources/{source}/runs/{number}/merge")
  List<Outcome> merge(
      @PathVariable UUID source, @PathVariable long number, @RequestBody List<Item> items) {
    return sync.merge(source, number, items);
  }

  @PostMapping("/sources/{source}/runs/{number}/finish")
  Run finish(
      @PathVariable UUID source,
      @PathVariable long number,
      @RequestParam(defaultValue = "false") boolean force,
      @RequestParam(defaultValue = "false") boolean abort) {
    return sync.finish(source, number, force, abort);
  }
}

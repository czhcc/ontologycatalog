package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static io.ontologycatalog.OntologyDerivation.*;

import io.ontologycatalog.GenerationMetadata.Table;
import java.security.*;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api")
class GenerationApi {
  private final GenerationMetadata metadata;
  private final Catalog catalog;
  private final MappingValidator validator;
  private final ObjectMapper json;
  private final SemanticJobs jobs;

  GenerationApi(
      GenerationMetadata metadata,
      Catalog catalog,
      MappingValidator validator,
      ObjectMapper json,
      SemanticJobs jobs) {
    this.jobs = jobs;
    this.metadata = metadata;
    this.catalog = catalog;
    this.validator = validator;
    this.json = json;
  }

  record Input(
      List<Plan> plans, String token, String subtitle, String description, UUID semanticJob) {}

  record Result(GenerationDraft.Preview preview, String token) {}

  @GetMapping("/generation/tables")
  List<Table> tables(@RequestParam(required = false) String source) {
    return source == null ? metadata.read() : metadata.read(source);
  }

  private Model base(String domain, long expected, Input seed) {
    MappingValidator.domain(domain);
    require(expected >= 0, "版本无效");
    Catalog.Snapshot current;
    try {
      current = catalog.load(domain, false, null);
    } catch (Catalog.Missing e) {
      if (expected != 0) throw new Catalog.Conflict();
      if (seed == null) return new Model(domain, null, List.of(), List.of());
      // Include the initial display name and description in both preview and confirmation.
      return new Model(
          domain, seed.description(), List.of(), List.of(), seed.subtitle(), null, null, null);
    }
    if (current.revision() != expected) throw new Catalog.Conflict();
    return current.model();
  }

  @PostMapping("/domains/{domain}/generation/analyze")
  List<Plan> analyze(
      @PathVariable String domain, @RequestParam long expected, @RequestBody List<String> tables) {
    Model original = base(domain, expected, null);
    require(tables != null && !tables.isEmpty(), "请选择数据表");
    var set = new HashSet<>(tables);
    var available = metadata.read();
    var selected = available.stream().filter(t -> set.contains(t.table())).toList();
    require(selected.size() == tables.size(), "表重复或未授权，请刷新源表目录");
    return OntologyDerivation.analyze(selected, original, available);
  }

  @PostMapping("/domains/{domain}/generation/preview")
  Result preview(
      @PathVariable String domain, @RequestParam long expected, @RequestBody Input input) {
    Model original = base(domain, expected, input);
    var tables = metadata.read();
    if (input.semanticJob() != null) {
      var job = jobs.get(domain, input.semanticJob());
      require(Set.of("DONE", "PARTIAL").contains(job.status()), "请载入已完成的编译任务");
      if (job.state().revision != expected) throw new Catalog.Conflict();
      require(tables.containsAll(job.state().schema), "源表结构已变化，请重新编译");
      require(
          input.plans() != null
              && input.plans().stream()
                  .allMatch(p -> p != null && job.state().terms.containsKey(p.table())),
          "生成方案包含任务之外的数据表");
    }
    var draft = GenerationDraft.build(original, tables, input.plans());
    validator.check(draft.model());
    // Bind confirmation to this base revision, result, and selected physical schema.
    var selected = new HashSet<String>();
    for (var p : input.plans()) if (p.role() != Role.SKIP) selected.add(p.table());
    var state =
        List.of(
            expected,
            draft.model(),
            tables.stream().filter(t -> selected.contains(t.table())).toList());
    try {
      var digest = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(state));
      return new Result(draft, HexFormat.of().formatHex(digest));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @Transactional
  @PostMapping("/domains/{domain}/generation/draft")
  Catalog.Snapshot saveDraft(
      @PathVariable String domain, @RequestParam long expected, @RequestBody Input input) {
    require(input.token() != null, "请先预览模型");
    var current = preview(domain, expected, input);
    require(current.token().equals(input.token()), "结构或生成结果已变化，请重新预览");
    require(!current.preview().changes().isEmpty(), "没有新增映射，无需保存");
    return catalog.save(current.preview().model(), expected, false);
  }
}

package io.ontologycatalog;

import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Api {
  private final Workspace workspace;
  private final Catalog catalog;
  private final ObjectQueries queries;
  private final Postgres pg;
  private final MappingValidator validator;

  Api(
      Workspace workspace,
      Catalog catalog,
      ObjectQueries queries,
      Postgres pg,
      MappingValidator validator) {
    this.workspace = workspace;
    this.catalog = catalog;
    this.queries = queries;
    this.pg = pg;
    this.validator = validator;
  }

  @GetMapping("/tables")
  List<Postgres.Field> tables() {
    return pg.fields();
  }

  @GetMapping("/domains")
  List<Map<String, Object>> domains() {
    return catalog.domains();
  }

  @GetMapping("/domains/{domain}/history")
  List<Map<String, Object>> history(@PathVariable String domain) {
    return catalog.history(domain);
  }

  @GetMapping("/domains/{domain}")
  Catalog.Snapshot model(
      @PathVariable String domain,
      @RequestParam(defaultValue = "false") boolean live,
      @RequestParam(required = false) Long revision) {
    return catalog.load(domain, live, revision);
  }

  @GetMapping(value = "/domains/{domain}/export.ttl", produces = "text/turtle;charset=UTF-8")
  org.springframework.http.ResponseEntity<String> export(@PathVariable String domain) {
    MappingValidator.domain(domain);
    var snapshot = catalog.load(domain, true, null);
    return org.springframework.http.ResponseEntity.ok()
        .header(
            "Content-Disposition",
            "attachment; filename=\"" + domain + "-v" + snapshot.revision() + ".ttl\"")
        .body(KnowledgeTurtle.export(snapshot, workspace.list(domain, true)));
  }

  @PostMapping("/validate")
  Map<String, Boolean> validate(@RequestBody Model model) {
    validator.check(model);
    return Map.of("valid", true);
  }

  @PutMapping("/domains/{domain}")
  Catalog.Snapshot save(
      @PathVariable String domain,
      @RequestParam long expected,
      @RequestParam(defaultValue = "false") boolean publish,
      @RequestBody Model model) {
    Model.require(domain.equals(model.domain()), "领域不匹配");
    return catalog.save(model, expected, publish);
  }

  @GetMapping("/domains/{domain}/objects/{type}")
  ObjectQueries.Result objects(
      @PathVariable String domain,
      @PathVariable String type,
      @RequestParam(required = false) String property,
      @RequestParam(required = false) String value,
      @RequestParam(defaultValue = "50") int limit,
      @RequestParam(defaultValue = "0") int offset) {
    return queries.list(domain, type, property, value, limit, offset);
  }

  @GetMapping("/domains/{domain}/objects/{type}/links/{name}")
  ObjectQueries.Result links(
      @PathVariable String domain,
      @PathVariable String type,
      @PathVariable String name,
      @RequestParam String id,
      @RequestParam(defaultValue = "50") int limit,
      @RequestParam(defaultValue = "0") int offset) {
    return queries.traverse(domain, type, name, id, limit, offset);
  }
}

@RestControllerAdvice
class ApiErrors {
  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  Map<String, String> unreadable(
      org.springframework.http.converter.HttpMessageNotReadableException e) {
    return Map.of("message", "请核对 JSON 格式、UUID 及字段内容");
  }

  @ExceptionHandler(IllegalArgumentException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  Map<String, String> invalid(IllegalArgumentException e) {
    return Map.of("message", e.getMessage());
  }

  @ExceptionHandler(Catalog.Missing.class)
  @ResponseStatus(HttpStatus.NOT_FOUND)
  Map<String, String> missing() {
    return Map.of("message", "未找到对应的模型版本");
  }

  @ExceptionHandler(Catalog.Conflict.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  Map<String, String> conflict() {
    return Map.of("message", "当前版本已变更，请重新加载并合并修改");
  }

  @ExceptionHandler(DataAccessException.class)
  @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
  Map<String, String> unavailable() {
    return Map.of("message", "数据库访问失败，请检查连接、权限及表结构");
  }
}

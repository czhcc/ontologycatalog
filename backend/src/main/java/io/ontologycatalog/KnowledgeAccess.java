// Adapted from Unity Catalog ServerKnowledgeAccess (Apache-2.0).
package io.ontologycatalog;

import static io.ontologycatalog.Access.*;
import static io.ontologycatalog.Model.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
class KnowledgeAccess {
  private final Api api;
  private final Workspace pages;
  private final KnowledgeSearch search;
  private final ObjectQueries queries;
  private final JdbcTemplate db;
  private final Identities ids;
  private final Visibility visible;

  KnowledgeAccess(
      Api api,
      Workspace pages,
      KnowledgeSearch search,
      ObjectQueries queries,
      JdbcTemplate db,
      Identities ids,
      Visibility visible) {
    this.api = api;
    this.pages = pages;
    this.search = search;
    this.queries = queries;
    this.db = db;
    this.ids = ids;
    this.visible = visible;
  }

  @Transactional
  public Object call(String tool, JsonNode args) {
    String d = args.path("domain").asText("").replaceFirst("^domains/", ""),
        type = args.path("object_type").asText("");
    String id = args.path("object_id").asText("");
    int limit = args.path("limit").asInt(50), offset = args.path("offset").asInt(0);
    return switch (tool) {
      case "ontology_list_domains" -> {
        var list = api.domains();
        int start = Integer.parseInt(args.path("page_token").asText("0"));
        require(start >= 0 && start <= list.size(), "页码无效");
        int end = Math.min(list.size(), start + args.path("page_size").asInt(50));
        var result = new LinkedHashMap<String, Object>();
        result.put(
            "domains",
            list.subList(start, end).stream()
                .map(
                    row -> {
                      Map<String, Object> item = new LinkedHashMap<>(row);
                      item.put("name", "domains/" + row.get("domain"));
                      return item;
                    })
                .toList());
        if (end < list.size()) result.put("next_page_token", Integer.toString(end));
        yield result;
      }
      case "ontology_search" ->
          find(args.path("search_query").asText(), args.path("max_results").asInt(5));
      case "ontology_get_asset_info" ->
          detail(
              args.path("asset_type").asText(),
              args.path("asset_id").asText(),
              args.path("page_offset").asInt(0),
              args.path("page_size").asInt(50));
      case "ontology_create_page" -> create(d, args);
      case "ontology_submit_feedback" -> {
        db.update(
            "insert into oc_knowledge_feedback(id,actor,question,query_text,outcome,details)"
                + " values(?,?,?,?,?,?)",
            UUID.randomUUID(),
            me().name(),
            args.path("user_question").asText(),
            args.path("search_query").asText(),
            args.path("outcome").asText(),
            args.toString());
        yield Map.of("accepted", true);
      }
      case "ontology_get_object_type" -> {
        var snap = api.model(d, true, null);
        yield Map.of(
            "revision",
            snap.revision(),
            "object",
            snap.model().object(type),
            "relationships",
            snap.model().links().stream()
                .filter(l -> type.equals(l.from()) || type.equals(l.to()))
                .toList());
      }
      case "ontology_get_object" ->
          queries.query(d, type, List.of(new ObjectQueries.Filter("", id)), 1, 0, true);
      case "ontology_query_objects" -> {
        var filters = new ArrayList<ObjectQueries.Filter>();
        for (var f : args.path("filters"))
          filters.add(
              new ObjectQueries.Filter(f.path("property").asText(), f.path("value").asText()));
        yield queries.query(d, type, filters, limit, offset, false);
      }
      case "ontology_get_related_objects" ->
          queries.traverse(d, type, args.path("relationship").asText(), id, limit, offset);
      default -> throw invalid("工具无效");
    };
  }

  private Object find(String q, int max) {
    if (q.isBlank()) return Map.of("results", List.of(), "partial", false);
    var found = search.search(q, "KNOWLEDGE", null, null, null, null, 0, max);
    var rows = new ArrayList<Map<String, Object>>();
    for (var h : found.items()) {
      var row = fields(h);
      row.put("rank", rows.size() + 1);
      if (h.sourceId() == null) row.remove("body");
      rows.add(row);
    }
    return Map.of("results", rows, "partial", found.partial());
  }

  private Map<String, Object> fields(KnowledgeSearch.Hit h) {
    var row = new LinkedHashMap<String, Object>();
    boolean snippet = h.sourceId() != null;
    row.put("kind", snippet ? "snippet" : "page");
    row.put("id", h.id());
    row.put("title", h.title());
    row.put("domains", h.domains());
    row.put("description", h.description());
    row.put("body", h.body());
    row.put("synonyms", h.synonyms());
    row.put("page_type", h.type());
    row.put("state", snippet ? "LEARNED" : "PUBLISHED");
    row.put("source", h.source());
    row.put("column", h.column());
    var links = new ArrayList<Map<String, String>>();
    for (var t : h.tables()) links.add(Map.of("asset_type", "table", "asset_id", t));
    if (h.url() != null) links.add(Map.of("asset_type", "url", "asset_id", h.url()));
    if (!snippet) {
      String domain = h.domains().getFirst();
      row.put("domain", "domains/" + domain);
      row.put("name", "pages/" + h.id());
      row.put("display_name", h.title());
      row.put(
          "revision",
          h.type().equals("DEFAULT")
              ? db.queryForObject(
                  "select max(revision) from oc_page_revision where published and page_id=?",
                  Long.class,
                  h.id())
              : db.queryForObject(
                  "select max(r.revision) from oc_revision r join uc_domains d on r.domain_id=d.id"
                      + " where r.published and d.domain_id=?",
                  Long.class,
                  domain));
      db.query(
          "select asset_type,asset_uuid,asset_url,category from uc_page_asset_links where page_id=?"
              + " and table_name is null",
          (org.springframework.jdbc.core.RowCallbackHandler)
              r -> {
                if ("EXTERNAL_URL".equals(r.getString(1)))
                  links.add(
                      Map.of(
                          "asset_type",
                          "url",
                          "asset_id",
                          r.getString(3),
                          "category",
                          r.getString(4)));
                else if (visible.page(r.getObject(2, UUID.class)))
                  links.add(
                      Map.of(
                          "asset_type",
                          "page",
                          "asset_id",
                          r.getString(2),
                          "category",
                          r.getString(4)));
              },
          h.id());
    } else row.put("version", h.hash());
    row.put("links", links);
    return row;
  }

  private Object detail(String kind, String name, int offset, int size) {
    if (kind.equals("knowledge_page")) {
      UUID id = UUID.fromString(name.replaceFirst("^pages/", ""));
      var hit = search.pages(List.of(id)).stream().findFirst().orElseThrow(Catalog.Missing::new);
      return fields(hit);
    }
    var assets = pages.assets();
    if (kind.equals("table"))
      return assets.stream()
          .filter(a -> name.equals(a.get("table")))
          .findFirst()
          .map(
              a -> {
                var result = new LinkedHashMap<>(a);
                result.put("columns", a.get("fields"));
                return result;
              })
          .orElseThrow(Catalog.Missing::new);
    boolean catalog = kind.equals("catalog");
    var children =
        assets.stream()
            .map(a -> (String) a.get("table"))
            .filter(t -> catalog || t.startsWith(name + "."))
            .map(t -> catalog ? t.split("\\.")[0] : t)
            .distinct()
            .sorted()
            .toList();
    if (children.isEmpty() || catalog && !name.equals("business")) throw new Catalog.Missing();
    var result = new LinkedHashMap<String, Object>();
    result.put("name", name);
    result.put("children", children.stream().skip(offset).limit(size).toList());
    if (offset + size < children.size()) {
      if (offset + size <= 10000) result.put("next_page_offset", offset + size);
      else result.put("truncated", true);
    }
    return result;
  }

  private Object create(String d, JsonNode args) {
    me().edit(d);
    ids.lock();
    var key = args.has("request_id") ? UUID.fromString(args.path("request_id").asText()) : null;
    var fingerprint = Accounts.digest(args.toString());
    if (key != null) {
      var old =
          db.queryForList(
              "select fingerprint,page_id from oc_request_idempotency where actor=? and"
                  + " request_id=?",
              me().name(),
              key);
      if (!old.isEmpty()) {
        UUID id = (UUID) old.getFirst().get("page_id");
        if (!fingerprint.equals(old.getFirst().get("fingerprint")) || !pages.owns(id))
          throw new Catalog.Conflict();
        var latest = pages.history(d, id).stream().findFirst().orElseThrow(Catalog.Conflict::new);
        if (latest.published()) throw new Catalog.Conflict();
        return created(d, latest);
      }
    }
    var refs = new ArrayList<Ref>();
    var synonyms = new ArrayList<String>();
    args.path("synonyms").forEach(x -> synonyms.add(x.asText()));
    for (var link : args.path("linked_assets")) {
      String category = link.path("category").asText("RELATED_ASSETS"),
          asset = link.path("asset_id").asText();
      refs.add(
          switch (link.path("asset_type").asText()) {
            case "table" -> {
              check(
                  me().table(asset)
                      && api.tables().stream().anyMatch(f -> asset.equals(f.table())));
              yield new Ref(category, null, null, asset);
            }
            case "page" -> {
              UUID id = UUID.fromString(asset.replaceFirst("^pages/", ""));
              check(!search.pages(List.of(id)).isEmpty());
              yield new Ref(category, id, null, null);
            }
            default -> new Ref(category, null, asset, null);
          });
    }
    String body = args.path("content").asText();
    require(
        !args.path("title").asText().isBlank() && args.path("title").asText().length() <= 200,
        "标题应为 1 至 200 字符");
    require(body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 1048576, "正文过长");
    var draft =
        pages.save(
            d,
            0,
            false,
            new Workspace.Article(
                null,
                args.path("title").asText(),
                new Notes(
                    args.path("description").asText(null),
                    body,
                    me().name(),
                    synonyms,
                    refs,
                    null)));
    UUID id = draft.page().id();
    db.update("update oc_page_owner set origin='MCP' where page_id=?", id);
    if (key != null)
      db.update(
          "insert into oc_request_idempotency values(?,?,?,?)", me().name(), key, fingerprint, id);
    return created(d, draft);
  }

  private Object created(String d, Workspace.Edition e) {
    return Map.of(
        "name",
        "pages/" + e.page().id(),
        "display_name",
        e.page().title(),
        "revision",
        e.revision(),
        "domain",
        "domains/" + d,
        "state",
        "DRAFT",
        "asset_link_errors",
        List.of());
  }
}

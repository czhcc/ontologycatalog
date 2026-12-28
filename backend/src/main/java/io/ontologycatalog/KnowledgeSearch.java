package io.ontologycatalog;

import static io.ontologycatalog.MappingValidator.blank;
import static io.ontologycatalog.Model.*;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

// UC KnowledgeSearchRepository / SnippetFilterQuery adapted to tagged PG tables.
// Page and snippet IDs are namespaced even if callers supply their own page UUIDs.
@RestController
@RequestMapping("/api/knowledge")
class KnowledgeSearch {
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final Workspace workspace;

  KnowledgeSearch(JdbcTemplate db, ObjectMapper json, Workspace workspace) {
    this.db = db;
    this.json = json;
    this.workspace = workspace;
  }

  record Hit(
      UUID id,
      String type,
      String title,
      String description,
      String body,
      List<String> synonyms,
      List<String> tables,
      List<String> domains,
      UUID sourceId,
      String source,
      String externalId,
      String url,
      Instant updated,
      String column,
      String hash,
      UUID parent) {}

  record Results(List<Hit> items, int total, boolean partial) {}

  @org.springframework.beans.factory.annotation.Value("${oc.search.candidate-cap:2000}")
  int cap;

  @jakarta.annotation.PostConstruct
  void validateCap() {
    require(cap >= 1 && cap <= 10000, "候选上限应在 1 到 10000 之间");
  }

  private NamedParameterJdbcTemplate sql() {
    return new NamedParameterJdbcTemplate(db);
  }

  // UC matching() adapted to dual keys, including Han substring candidates in legacy terms.
  private List<UUID> candidates(
      boolean page,
      List<String> terms,
      String domain,
      String type,
      UUID source,
      String table,
      String schema) {
    var args = new HashMap<String, Object>();
    args.put("max", cap + 1);
    var a = Access.me();
    if (!a.admin() && a.domains().isEmpty()) return List.of();
    String stmt =
        page
            ? "select p.id from uc_pages p join uc_domains d on d.id=p.domain_id where"
                + " p.state='PUBLISHED'"
            : "select p.id from uc_snippets p join oc_source_config c on p.source_id=c.source_id"
                + " left join uc_domains d on d.id=c.domain_id where 1=1";
    if (!a.admin()) {
      stmt += " and d.domain_id in (:allowed)";
      args.put("allowed", a.domains().keySet());
      if (!page) {
        stmt +=
            " and not exists(select 1 from uc_snippet_asset_links l where l.snippet_id=p.id and"
                + " l.table_name is not null and not exists(select 1 from oc_asset_grant g where"
                + " g.username=:actor and (g.asset=l.table_name or g.asset=case when position(':'"
                + " in l.table_name)>0 then substring(l.table_name,1,position(':' in"
                + " l.table_name))||'*' else 'default:*' end or"
                + " g.asset=substring(l.table_name,1,position('.' in l.table_name)-1))))";
        args.put("actor", a.name());
      }
    }
    if (!blank(domain)) {
      if (page) stmt += " and d.domain_id=:domain";
      else
        stmt +=
            " and (d.domain_id=:domain or exists(select 1 from uc_snippet_asset_links ln join"
                + " oc_asset_tag tag on (tag.asset_name=ln.table_name or"
                + " tag.asset_name=substring(ln.table_name,1,position('.' in ln.table_name)-1))"
                + " join uc_domains dm on dm.tag_key=tag.tag_key where ln.snippet_id=p.id and"
                + " dm.domain_id=:domain))";
      args.put("domain", domain);
    }
    if (page && !blank(type) && !"KNOWLEDGE".equals(type) && !"PAGES".equals(type)) {
      stmt += " and p.page_type=:kind";
      args.put("kind", type);
    }
    if (!page && source != null) {
      stmt += " and p.source_id=:src";
      args.put("src", source);
    }
    if (!blank(table) || !blank(schema)) {
      String links =
          page
              ? "uc_page_asset_links l where (l.page_id=p.id or l.asset_uuid=p.mapping_uuid)"
              : "uc_snippet_asset_links l where l.snippet_id=p.id";
      stmt += " and exists(select 1 from " + links + " and l.table_name is not null";
      if (!blank(table)) {
        stmt += " and l.table_name=:table";
        args.put("table", table);
      }
      if (!blank(schema)) {
        stmt += " and substring(l.table_name,1,position('.' in l.table_name)-1)=:schema";
        args.put("schema", schema);
      }
      stmt += ")";
    }
    if (!terms.isEmpty()) {
      String ref = page ? "page_ref" : "snippet_ref";
      for (int i = 0; i < terms.size(); i++) {
        String term = terms.get(i);
        String match =
            "p.id in (select "
                + ref
                + " from uc_knowledge_terms where record_type='"
                + (page ? "PAGE" : "SNIPPET")
                + "' and term=:t"
                + i
                + ")";
        args.put("t" + i, term);
        if (chinese(term)) {
          args.put(
              "h" + i, "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
          for (String col :
              page
                  ? List.of("display_name", "body", "synonyms_json", "description")
                  : List.of("display_name", "body", "synonyms_json"))
            match += " or lower(p." + col + ") like :h" + i + " escape '!'";
        }
        stmt += " and (" + match + ")";
      }
    }
    return sql()
        .queryForList(
            stmt
                + " order by "
                + (page ? "p.display_name,p.id" : "p.create_time desc,p.id")
                + " limit :max",
            args,
            UUID.class);
  }

  private List<String> strings(String s) {
    return s == null ? List.of() : Arrays.asList(json.readValue(s, String[].class));
  }

  private Hit snippet(ResultSet r, List<String> tables, Map<String, List<String>> memberships)
      throws SQLException {
    var domains = new TreeSet<String>();
    if (r.getString("domain_id") != null) domains.add(r.getString("domain_id"));
    tables.forEach(t -> domains.addAll(memberships.getOrDefault(t, List.of())));
    var time = r.getTimestamp("source_update_time");
    domains.removeIf(d -> !Access.me().can(d, 1));
    return new Hit(
        r.getObject("id", UUID.class),
        "SNIPPET",
        r.getString("display_name"),
        null,
        r.getString("body"),
        strings(r.getString("synonyms_json")),
        tables,
        List.copyOf(domains),
        r.getObject("source_id", UUID.class),
        r.getString("source_name"),
        r.getString("external_id"),
        r.getString("url"),
        time == null ? null : time.toInstant(),
        r.getString("col"),
        r.getString("content_hash"),
        null);
  }

  private List<Hit> snippets(List<UUID> keys, Map<String, List<String>> memberships) {
    Map<UUID, List<String>> assets = new HashMap<>();
    if (keys.isEmpty()) return List.of();
    String ids = String.join(",", Collections.nCopies(keys.size(), "?"));
    Object[] args = keys.toArray();
    db.query(
        "select snippet_id,table_name from uc_snippet_asset_links where table_name is not null "
            + "and snippet_id in ("
            + ids
            + ") "
            + "order by position",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r ->
                assets
                    .computeIfAbsent(r.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(r.getString(2)),
        args);
    return db.query(
        """
        select n.*,s.display_name as source_name,d.domain_id,
        (select max(l.asset_url) from uc_snippet_asset_links l where l.snippet_id=n.id) as url,
        (select max(l.column_name) from uc_snippet_asset_links l where l.snippet_id=n.id) as col
        from uc_snippets n join uc_knowledge_sources s on s.id=n.source_id
        join oc_source_config c on c.source_id=s.id left join uc_domains d on d.id=c.domain_id
        """
            + " where n.id in ("
            + ids
            + ")"
            + " order by n.create_time desc,n.id",
        (r, i) ->
            snippet(r, assets.getOrDefault(r.getObject("id", UUID.class), List.of()), memberships),
        args);
  }

  @GetMapping("/snippets/{id}")
  Hit snippet(@PathVariable UUID id) {
    Access.check(Access.me().admin());
    return snippets(List.of(id), memberships()).stream()
        .findFirst()
        .orElseThrow(Catalog.Missing::new);
  }

  // Dynamic domain membership follows tags, including inherited schema tags.
  private Map<String, List<String>> memberships() {
    var tags = workspace.tags();
    Map<String, List<String>> members = new HashMap<>();
    var domainByTag = new HashMap<String, String>();
    db.query(
        "select tag_key,domain_id from uc_domains",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> domainByTag.put(r.getString(1), r.getString(2)));
    for (var table :
        db.queryForList(
            "select distinct table_name from uc_snippet_asset_links where table_name is not null",
            String.class)) {
      members.put(
          table,
          tags.stream()
              .filter(tag -> table.equals(tag.asset()) || table.startsWith(tag.asset() + "."))
              .map(t -> domainByTag.get(t.key()))
              .filter(Objects::nonNull)
              .distinct()
              .toList());
    }
    return members;
  }

  List<Hit> pages(List<UUID> keys) {
    if (keys.isEmpty()) return List.of();
    var args = Map.of("keys", keys);
    var byPage = new HashMap<UUID, Set<String>>();
    var byAsset = new HashMap<UUID, String>();
    sql()
        .query(
            "select page_id,asset_uuid,table_name from uc_page_asset_links where table_name is not"
                + " null and (page_id in (:keys) or asset_uuid in (select mapping_uuid from"
                + " uc_pages where id in (:keys)))",
            args,
            (org.springframework.jdbc.core.RowCallbackHandler)
                r -> {
                  byPage
                      .computeIfAbsent(r.getObject(1, UUID.class), k -> new TreeSet<>())
                      .add(r.getString(3));
                  byAsset.put(r.getObject(2, UUID.class), r.getString(3));
                });
    return sql()
        .query(
            """
select p.*,d.domain_id as domain_name from uc_pages p join uc_domains d on d.id=p.domain_id
where p.state='PUBLISHED' and p.id in (:keys) order by p.display_name,p.id
""",
            args,
            (r, i) -> {
              var id = r.getObject("id", UUID.class);
              var tables = byPage.getOrDefault(id, new TreeSet<>());
              var mapped = byAsset.get(r.getObject("mapping_uuid", UUID.class));
              if (mapped != null) tables.add(mapped);
              return new Hit(
                  id,
                  r.getString("page_type"),
                  r.getString("display_name"),
                  r.getString("description"),
                  r.getString("body"),
                  strings(r.getString("synonyms_json")),
                  tables.stream().filter(Access.me()::table).toList(),
                  List.of(r.getString("domain_name")),
                  null,
                  null,
                  null,
                  null,
                  null,
                  mapped != null && Access.me().table(mapped) ? r.getString("page_column") : null,
                  null,
                  r.getObject("applies_to", UUID.class));
            })
        .stream()
        .filter(h -> Access.me().can(h.domains().getFirst(), 1))
        .toList();
  }

  private static boolean match(String text, String term) {
    return text != null && text.toLowerCase(Locale.ROOT).contains(term);
  }

  private static boolean chinese(String term) {
    return term.codePoints()
        .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
  }

  private static void add(List<KeywordRanker.Posting> list, Hit hit, String term, String field) {
    list.add(new KeywordRanker.Posting(hit.id(), field, term));
  }

  @GetMapping("/search")
  Results search(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(required = false) String type,
      @RequestParam(required = false) String domain,
      @RequestParam(required = false) String schema,
      @RequestParam(required = false) String table,
      @RequestParam(required = false) UUID source,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "50") int limit) {
    var terms = KnowledgeTokenizer.queryTokens(q);
    require(
        (q.isBlank() || !terms.isEmpty())
            && terms.size() <= 24
            && limit > 0
            && limit <= 500
            && offset >= 0,
        "检索参数无效，最多 24 个词");
    terms = terms.stream().distinct().toList();
    var hits = new ArrayList<Hit>();
    boolean partial = false;
    if (source == null && (blank(type) || !type.equals("SNIPPET"))) {
      var keys = candidates(true, terms, domain, type, source, table, schema);
      partial = keys.size() > cap;
      hits.addAll(pages(keys.stream().limit(cap).toList()));
    }
    if (blank(type) || type.equals("KNOWLEDGE") || type.equals("SNIPPET")) {
      var keys = candidates(false, terms, domain, type, source, table, schema);
      partial |= keys.size() > cap;
      hits.addAll(snippets(keys.stream().limit(cap).toList(), memberships()));
    }
    if (source == null && (blank(type) || type.equals("TABLE") || type.equals("COLUMN"))) {
      try {
        for (var asset : workspace.assets()) {
          String name = (String) asset.get("table");
          @SuppressWarnings("unchecked")
          var domains = (List<String>) asset.get("domains");
          hits.add(physical(name, null, null, domains));
          for (Object f : (List<?>) asset.get("fields")) {
            var col = (Postgres.Field) f;
            hits.add(physical(name, col.column(), col.comment(), domains));
          }
        }
      } catch (org.springframework.dao.DataAccessException e) {
        if (!blank(type)) throw e;
      }
    }
    hits.removeIf(
        h ->
            (!blank(type)
                    && !"KNOWLEDGE".equals(type)
                    && !"PAGES".equals(type)
                    && !type.equals(h.type()))
                || (source != null && !source.equals(h.sourceId()))
                || (!blank(domain) && !h.domains().contains(domain))
                || (!blank(table) && !h.tables().contains(table))
                || (!blank(schema)
                    && h.tables().stream().noneMatch(t -> t.startsWith(schema + "."))));
    if (!terms.isEmpty() && !hits.isEmpty()) {
      var matches = new HashMap<String, List<KeywordRanker.Posting>>();
      new NamedParameterJdbcTemplate(db)
          .query(
              "select record_type,record_id,field,term from uc_knowledge_terms where term in"
                  + " (:terms) and record_id in (:ids)",
              Map.of("terms", terms, "ids", hits.stream().map(Hit::id).toList()),
              (org.springframework.jdbc.core.RowCallbackHandler)
                  r -> {
                    var id = r.getObject(2, UUID.class);
                    matches
                        .computeIfAbsent(r.getString(1) + id, k -> new ArrayList<>())
                        .add(new KeywordRanker.Posting(id, r.getString(3), r.getString(4)));
                  });
      Map<Hit, Double> scores = new IdentityHashMap<>();
      for (var hit : hits) {
        boolean asset = "TABLE".equals(hit.type()) || "COLUMN".equals(hit.type());
        var posts =
            new ArrayList<>(
                matches.getOrDefault(
                    (hit.sourceId() == null ? "PAGE" : "SNIPPET") + hit.id(), List.of()));
        if (!Access.me().admin() && hit.sourceId() == null && !asset) {
          var allowed = new HashSet<String>();
          hit.tables().forEach(t -> allowed.addAll(KnowledgeTokenizer.tokens(t)));
          if (hit.column() != null) allowed.addAll(KnowledgeTokenizer.tokens(hit.column()));
          posts.removeIf(p -> p.field().equals("asset") && !allowed.contains(p.term()));
        }
        for (String term : terms) {
          // Historical V3 postings have whole Han sequences; match substrings without rebuilding
          // published pages.
          if (asset || chinese(term)) {
            if (match(hit.title(), term) || hit.synonyms().stream().anyMatch(s -> match(s, term)))
              add(posts, hit, term, "title");
            else if (match(hit.description(), term)) add(posts, hit, term, "description");
            else if (match(hit.body(), term)) add(posts, hit, term, "body");
          }
        }
        boolean exact = hit.tables().stream().anyMatch(t -> t.equalsIgnoreCase(q.strip()));
        var ranks = KeywordRanker.rank(posts, terms, exact ? Set.of(hit.id()) : Set.of());
        if (!ranks.isEmpty()) scores.put(hit, ranks.getFirst().score());
      }
      hits.removeIf(h -> !scores.containsKey(h));
      hits.sort(
          Comparator.comparingInt((Hit h) -> h.sourceId() != null ? 1 : 0)
              .thenComparing(Comparator.comparingDouble((Hit h) -> scores.get(h)).reversed())
              .thenComparing(Hit::id));
    }
    return new Results(hits.stream().skip(offset).limit(limit).toList(), hits.size(), partial);
  }

  private static Hit physical(String name, String column, String comment, List<String> domains) {
    String title = column == null ? name : name + "." + column;
    return new Hit(
        UUID.nameUUIDFromBytes(title.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        column == null ? "TABLE" : "COLUMN",
        title,
        comment,
        null,
        List.of(),
        List.of(name),
        domains,
        null,
        null,
        null,
        null,
        null,
        column,
        null,
        null);
  }
}

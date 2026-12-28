package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

// UC default page lifecycle adapted to independent, append-only revisions.
@RestController
@RequestMapping("/api")
class Workspace {
  private final JdbcTemplate db;
  private final Identities ids;
  private final PageProjection projection;
  private final ObjectMapper json;
  private final Postgres pg;
  private final Catalog catalog;

  Workspace(
      JdbcTemplate db,
      Identities ids,
      PageProjection projection,
      ObjectMapper json,
      Postgres pg,
      Catalog catalog) {
    this.db = db;
    this.ids = ids;
    this.projection = projection;
    this.json = json;
    this.pg = pg;
    this.catalog = catalog;
  }

  record Article(UUID id, String title, Notes notes) {}

  record Edition(long revision, boolean published, Article page) {}

  record Target(
      UUID id, String domain, String type, String name, String description, UUID parent) {}

  record Tag(String asset, String key, String value) {}

  private UUID domainId(String domain) {
    return db
        .query(
            "select id from uc_domains where domain_id=?",
            (r, i) -> r.getObject(1, UUID.class),
            domain)
        .stream()
        .findFirst()
        .orElseThrow(Catalog.Missing::new);
  }

  @GetMapping("/targets")
  List<Target> targets() {
    return db.query(
        """
        select p.id,d.domain_id,p.page_type,p.display_name,p.description,p.applies_to
        from uc_pages p join uc_domains d on d.id=p.domain_id where p.state='PUBLISHED'
        order by d.domain_id,p.page_type,p.display_name,p.id
        """,
        (r, i) ->
            new Target(
                r.getObject(1, UUID.class),
                r.getString(2),
                r.getString(3),
                r.getString(4),
                r.getString(5),
                r.getObject(6, UUID.class)));
  }

  @GetMapping("/domains/{domain}/pages")
  List<Edition> list(
      @PathVariable String domain, @RequestParam(defaultValue = "false") boolean live) {
    return db.query(
        """
select r.revision,r.published,r.content from oc_page_revision r
join oc_identity i on i.id=r.page_id where i.domain_id=? and
r.revision=(select max(v.revision) from oc_page_revision v where v.page_id=r.page_id and (not ? or v.published))
order by r.created_at desc
""",
        (r, i) ->
            new Edition(
                r.getLong(1), r.getBoolean(2), json.readValue(r.getString(3), Article.class)),
        domainId(domain),
        live);
  }

  @GetMapping("/domains/{domain}/pages/{id}/history")
  List<Edition> history(@PathVariable String domain, @PathVariable UUID id) {
    return db.query(
        """
select r.revision,r.published,r.content from oc_page_revision r join oc_identity i on i.id=r.page_id
where i.domain_id=? and i.id=? order by r.revision desc
""",
        (r, i) ->
            new Edition(
                r.getLong(1), r.getBoolean(2), json.readValue(r.getString(3), Article.class)),
        domainId(domain),
        id);
  }

  private long last(UUID domain, UUID page) {
    return db.queryForObject(
        """
select coalesce(max(revision),0) from oc_page_revision r join oc_identity i on i.id=r.page_id
where i.domain_id=? and i.id=?
""",
        Long.class,
        domain,
        page);
  }

  @PutMapping("/domains/{domain}/pages")
  @Transactional
  public Edition save(
      @PathVariable String domain,
      @RequestParam long expected,
      @RequestParam(defaultValue = "false") boolean publish,
      @RequestBody Article input) {
    ids.lock();
    UUID owner = domainId(domain), id = input.id() == null ? UUID.randomUUID() : input.id();
    MappingValidator.label(input.title());
    var article = new Article(id, input.title(), notes(input.notes()));
    KnowledgeRules.checkNotes("DEFAULT", article.notes());
    if (input.id() != null && expected == 0)
      require(
          db.queryForObject("select count(*) from oc_identity where id=?", Integer.class, id) == 0,
          "该标识已使用");
    ids.reserve(owner, id, "DEFAULT");
    if (last(owner, id) != expected) throw new Catalog.Conflict();
    if (publish) {
      catalog.load(domain, true, null);
      projection.article(owner, id, article.title(), article.notes());
    }
    db.update(
        "insert into oc_page_revision(page_id,revision,published,content) values(?,?,?,?)",
        id,
        expected + 1,
        publish,
        json.writeValueAsString(article));
    return new Edition(expected + 1, publish, article);
  }

  @DeleteMapping("/domains/{domain}/pages/{id}")
  @Transactional
  public Map<String, Boolean> deletePage(
      @PathVariable String domain, @PathVariable UUID id, @RequestParam long expected) {
    ids.lock();
    long revision = last(domainId(domain), id);
    if (revision == 0) throw new Catalog.Missing();
    if (revision != expected) throw new Catalog.Conflict();
    db.update("delete from uc_pages where id=? and page_type='DEFAULT'", id);
    projection.validateReferences();
    db.update("delete from oc_page_revision where page_id=?", id);
    return Map.of("deleted", true);
  }

  @DeleteMapping("/domains/{domain}")
  @Transactional
  public Map<String, Boolean> deleteDomain(
      @PathVariable String domain,
      @RequestParam long expected,
      @RequestParam(defaultValue = "false") boolean force) {
    ids.lock();
    UUID id = domainId(domain);
    var head = catalog.load(domain, false, null);
    if (head.revision() != expected) throw new Catalog.Conflict();
    require(list(domain, false).isEmpty(), "请先移除领域中的独立知识页");
    require(
        force
            || (head.model().objects().isEmpty()
                && db.queryForObject(
                        "select count(*) from uc_pages where domain_id=?", Integer.class, id)
                    == 0),
        "领域非空，需明确确认删除");
    db.update("delete from uc_pages where domain_id=?", id);
    projection.validateReferences();
    db.update("delete from oc_revision where domain_id=?", id);
    db.update("delete from uc_domains where id=?", id);
    return Map.of("deleted", true);
  }

  @GetMapping("/tags")
  List<Tag> tags() {
    return db.query(
        "select asset_name,tag_key,tag_value from oc_asset_tag order by asset_name,tag_key",
        (r, i) -> new Tag(r.getString(1), r.getString(2), r.getString(3)));
  }

  @PutMapping("/tags")
  @Transactional
  public Tag tag(@RequestBody Tag tag) {
    TagKeys.validate(tag.key());
    require(tag.asset() != null && tag.value() != null && tag.value().length() <= 512, "标签或值无效");
    require(
        pg.fields().stream()
            .anyMatch(
                f -> f.table().equals(tag.asset()) || f.table().startsWith(tag.asset() + ".")),
        "找不到可读表或 Schema");
    ids.lock();
    if (db.update(
            "update oc_asset_tag set tag_value=? where asset_name=? and tag_key=?",
            tag.value(),
            tag.asset(),
            tag.key())
        == 0)
      db.update("insert into oc_asset_tag values(?,?,?)", tag.asset(), tag.key(), tag.value());
    return tag;
  }

  @DeleteMapping("/tags")
  @Transactional
  public Map<String, Boolean> untag(@RequestParam String asset, @RequestParam String key) {
    ids.lock();
    return Map.of(
        "deleted",
        db.update("delete from oc_asset_tag where asset_name=? and tag_key=?", asset, key) > 0);
  }

  // UC DomainRepository membership: a tag key on a schema also covers its tables.
  @GetMapping("/assets")
  List<Map<String, Object>> assets() {
    var tags = tags();
    var domains = catalog.domains();
    var grouped = new TreeMap<String, List<Postgres.Field>>();
    for (var field : pg.fields())
      grouped.computeIfAbsent(field.table(), k -> new ArrayList<>()).add(field);
    var result = new ArrayList<Map<String, Object>>();
    grouped.forEach(
        (table, fields) -> {
          var applied =
              tags.stream()
                  .filter(t -> t.asset().equals(table) || table.startsWith(t.asset() + "."))
                  .toList();
          var members =
              domains.stream()
                  .filter(d -> applied.stream().anyMatch(t -> t.key().equals(d.get("tag_key"))))
                  .map(d -> d.get("domain"))
                  .toList();
          result.add(Map.of("table", table, "fields", fields, "tags", applied, "domains", members));
        });
    return result;
  }
}

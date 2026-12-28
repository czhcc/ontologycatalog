package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Port of Unity Catalog's PageRepository publication rules to an atomic, domain-scoped projection.
 * The immutable manifest remains the runtime input.
 */
@Component
class PageProjection {
  private final EntityManager em;
  private final JdbcTemplate db;

  private final KnowledgeIndexRepository index;
  private final Postgres pg;
  private final tools.jackson.databind.ObjectMapper json;

  PageProjection(
      EntityManager em,
      JdbcTemplate db,
      KnowledgeIndexRepository index,
      Postgres pg,
      tools.jackson.databind.ObjectMapper json) {
    this.pg = pg;
    this.json = json;
    this.index = index;
    this.em = em;
    this.db = db;
  }

  private static UUID id(String key) {
    return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
  }

  private static UUID asset(String table) {
    return id("postgres:" + table);
  }

  private record Entry(PageDAO page, String apiName, Notes notes, Object mapping) {}

  private PageDAO.PageDAOBuilder page(UUID domain, UUID id, String kind, String label) {
    return PageDAO.builder()
        .id(id)
        .domainId(domain)
        .pageType(kind)
        .displayName(label)
        .state("PUBLISHED");
  }

  private Map<UUID, Entry> entries(UUID domain, Model m) {
    var entries = new LinkedHashMap<UUID, Entry>();
    if (m == null) return entries;
    for (var o : m.objects()) {
      var cls = page(domain, o.id(), "CLASS", o.label()).build();
      var binding = new ObjectType(o.name(), o.label(), o.key(), o.title(), o.sources(), List.of());
      entries.put(o.id(), new Entry(cls, o.name(), notes(o.notes()), binding));
      for (var p : o.properties()) {
        var prop = page(domain, p.id(), "PROPERTY", p.label()).datatype(p.type()).appliesTo(o.id());
        if (!MappingValidator.blank(p.table()))
          prop.mappingType("POSTGRES_TABLE").mappingUuid(asset(p.table())).pageColumn(p.column());
        entries.put(p.id(), new Entry(prop.build(), p.name(), notes(p.notes()), p));
      }
    }
    for (var l : m.links()) {
      var rel =
          page(domain, l.id(), "RELATIONSHIP", l.label())
              .origin(m.endpoint(l.from()))
              .destination(m.endpoint(l.to()))
              .cardinality(l.cardinality())
              .build();
      entries.put(l.id(), new Entry(rel, l.name(), notes(l.notes()), l));
    }
    return entries;
  }

  void replace(UUID domain, Model model, Model previous, Date now) {
    var before = entries(domain, previous);
    var next = entries(domain, model);
    // Release names first to permit atomic swaps. Never delete independent knowledge pages.
    for (var e : before.entrySet()) {
      if (!next.containsKey(e.getKey()))
        db.update(
            "delete from uc_pages where id=? and domain_id=? and page_type<>'DEFAULT'",
            e.getKey(),
            domain);
      else if (!e.getValue().equals(next.get(e.getKey())))
        db.update("update uc_pages set published_display_name=null where id=?", e.getKey());
    }
    for (var e : next.entrySet())
      if (!e.getValue().equals(before.get(e.getKey()))) write(e.getValue(), now);
    validateReferences();
  }

  void article(UUID domain, UUID id, String title, Notes n) {
    write(new Entry(page(domain, id, "DEFAULT", title).build(), title, notes(n), null), new Date());
    validateReferences();
  }

  private void write(Entry entry, Date now) {
    PageDAO p = entry.page();
    UUID uid = p.getId();
    Notes n = entry.notes();
    p.setDescription(n.description());
    p.setBody(n.body());
    p.setOwnerId(n.owner());
    p.setAxioms(n.axioms());
    p.setSynonymsJson(json.writeValueAsString(n.synonyms()));
    p.setPublishedDisplayName(publishedNameKey(p));
    require(
        db.queryForObject(
                "select count(*) from uc_pages where domain_id=? and published_display_name=? and"
                    + " id<>?",
                Integer.class,
                p.getDomainId(),
                p.getPublishedDisplayName(),
                uid)
            == 0,
        "该作用域中已有同名定义");
    PageDAO existing = em.find(PageDAO.class, uid);
    p.setCreateTime(existing == null ? now : existing.getCreateTime());
    p.setUpdateTime(now);
    if (existing != null) {
      db.update("delete from uc_knowledge_terms where record_type='PAGE' and record_id=?", uid);
      db.update("delete from uc_page_asset_links where page_id=?", uid);
      db.update("delete from oc_object_key where class_id=?", uid);
      db.update("delete from oc_link_mapping where relationship_id=?", uid);
      em.merge(p);
    } else em.persist(p);
    var links = new ArrayList<PageAssetLinkDAO>();
    var assets = new HashMap<UUID, String>();
    if (entry.mapping() instanceof ObjectType o) {
      for (var s : o.sources()) {
        assets.put(asset(s.table()), s.table());
        links.add(
            PageAssetLinkDAO.builder()
                .id(id(uid + ":" + s.table()))
                .pageId(uid)
                .category("DATA_MAPPING")
                .assetType("POSTGRES_TABLE")
                .tableName(s.table())
                .assetScopeId("business")
                .assetUuid(asset(s.table()))
                .createTime(now)
                .build());
      }
    }
    if (entry.mapping() instanceof Property prop && p.getMappingUuid() != null)
      assets.put(p.getMappingUuid(), prop.table());
    for (var ref : n.refs()) {
      var link =
          PageAssetLinkDAO.builder()
              .id(UUID.randomUUID())
              .pageId(uid)
              .category(ref.category())
              .createTime(now);
      if (ref.target() != null) link.assetType("ACCOUNT_PAGE").assetUuid(ref.target());
      else if (ref.table() != null) {
        require(pg.fields().stream().anyMatch(f -> f.table().equals(ref.table())), "引用表不可读");
        assets.put(asset(ref.table()), ref.table());
        link.assetType("POSTGRES_TABLE")
            .tableName(ref.table())
            .assetUuid(asset(ref.table()))
            .assetScopeId("business");
      } else link.assetType("EXTERNAL_URL").assetUrl(ref.url());
      links.add(link.build());
    }
    index.indexPage(
        em.unwrap(org.hibernate.Session.class), p, links, assets, entry.apiName(), n.synonyms());
    em.flush();
    links.forEach(em::persist);
    em.flush();
    if (entry.mapping() instanceof ObjectType o) {
      db.update("insert into oc_object_key values (?,?,?,?)", uid, o.name(), o.key(), o.title());
      for (var s : o.sources()) {
        int dot = s.table().indexOf('.');
        db.update(
            "insert into oc_source_key values (?,?,?,?)",
            id(uid + ":" + s.table()),
            s.table().substring(0, dot),
            s.table().substring(dot + 1),
            s.column());
      }
    }
    if (entry.mapping() instanceof Link l && !"LOGICAL".equals(l.method()))
      db.update(
          "insert into oc_link_mapping values (?,?,?,?,?,?,?,?,?,?,?)",
          uid,
          l.name(),
          l.inverse(),
          l.method(),
          l.foreignProperty(),
          l.table(),
          l.sourceColumn(),
          l.targetColumn(),
          l.backing(),
          l.sourceLink(),
          l.targetLink());
  }

  // Validate against the final transaction state, including incoming links from other domains.
  void validateReferences() {
    require(
        db.queryForObject(
                """
                select count(*) from uc_pages p
                left join uc_pages a on p.origin=a.id and a.page_type='CLASS'
                left join uc_pages b on p.destination=b.id and b.page_type='CLASS'
                where p.page_type='RELATIONSHIP' and (a.id is null or b.id is null)
                """,
                Integer.class)
            == 0,
        "关系端点不是已发布的对象，或对象仍被其他领域引用");
    Map<UUID, List<UUID>> hierarchy = new HashMap<>();
    db.query(
        """
        select l.page_id,l.category,l.asset_uuid,p.page_type
        from uc_page_asset_links l left join uc_pages p on p.id=l.asset_uuid
        where l.asset_type='ACCOUNT_PAGE'
        """,
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> {
              UUID from = r.getObject(1, UUID.class), to = r.getObject(3, UUID.class);
              String category = r.getString(2), kind = r.getString(4);
              require(kind != null, "目标不存在或仍被引用，请先解除引用");
              require(!from.equals(to), "页面不能引用自身");
              String expected = KnowledgeRules.requiredType(category);
              require(expected == null || expected.equals(kind), "语义关系目标类型不匹配");
              if (category.equals("CHILD_OF") || category.equals("CHILD_RELATIONSHIP_OF"))
                hierarchy.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
            });
    Set<UUID> done = new HashSet<>();
    for (UUID id : hierarchy.keySet()) visit(id, hierarchy, new HashSet<>(), done);
  }

  private void visit(UUID id, Map<UUID, List<UUID>> edges, Set<UUID> path, Set<UUID> done) {
    if (done.contains(id)) return;
    require(path.add(id), "继承关系存在循环");
    for (var next : edges.getOrDefault(id, List.of())) visit(next, edges, path, done);
    path.remove(id);
    done.add(id);
  }

  // From Unity Catalog PageRepository.publishedNameKey (Apache-2.0).
  static String publishedNameKey(PageDAO page) {
    String name = page.getDisplayName();
    return switch (page.getPageType()) {
      case "DEFAULT", "CLASS" -> name;
      case "PROPERTY" -> page.getAppliesTo() == null ? null : name + "\u001f" + page.getAppliesTo();
      case "RELATIONSHIP" ->
          page.getOrigin() == null || page.getDestination() == null
              ? null
              : name + "\u001f" + page.getOrigin() + "\u001f" + page.getDestination();
      default -> throw invalid("Invalid page_type");
    };
  }
}

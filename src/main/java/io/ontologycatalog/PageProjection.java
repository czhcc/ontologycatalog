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

  PageProjection(EntityManager em, JdbcTemplate db, KnowledgeIndexRepository index) {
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

  private PageDAO.PageDAOBuilder page(
      UUID domain, String key, String type, String label, Date now) {
    return PageDAO.builder()
        .id(id(domain + ":" + type + ":" + key))
        .domainId(domain)
        .pageType(type)
        .displayName(label)
        .state("PUBLISHED")
        .createTime(now)
        .updateTime(now);
  }

  private void persist(
      PageDAO page, String apiName, List<PageAssetLinkDAO> links, Map<UUID, String> assets) {
    page.setPublishedDisplayName(publishedNameKey(page));
    em.persist(page);
    index.indexPage(em.unwrap(org.hibernate.Session.class), page, links, assets, apiName);
  }

  void replace(UUID domain, Model model, Date now) {
    db.update("delete from uc_pages where domain_id=?", domain);
    Map<String, UUID> classes = new HashMap<>();
    for (var o : model.objects()) {
      var cls = page(domain, o.name(), "CLASS", o.label(), now).description(o.label()).build();
      List<PageAssetLinkDAO> links = new ArrayList<>();
      Map<UUID, String> assets = new HashMap<>();
      classes.put(o.name(), cls.getId());
      for (var s : o.sources()) {
        assets.put(asset(s.table()), s.table());
        links.add(
            PageAssetLinkDAO.builder()
                .id(id(cls.getId() + ":" + s.table()))
                .pageId(cls.getId())
                .category("DATA_MAPPING")
                .assetType("POSTGRES_TABLE")
                .assetScopeId("business")
                .assetUuid(asset(s.table()))
                .createTime(now)
                .build());
      }
      persist(cls, o.name(), links, assets);
      links.forEach(em::persist);
      for (var p : o.properties()) {
        persist(
            page(domain, o.name() + "." + p.name(), "PROPERTY", p.label(), now)
                .appliesTo(cls.getId())
                .datatype(p.type())
                .mappingType("POSTGRES_TABLE")
                .mappingUuid(asset(p.table()))
                .pageColumn(p.column())
                .build(),
            p.name(),
            List.of(),
            assets);
      }
    }
    for (var l : model.links()) {
      persist(
          page(domain, l.name(), "RELATIONSHIP", l.label(), now)
              .origin(classes.get(l.from()))
              .destination(classes.get(l.to()))
              .cardinality(l.cardinality())
              .build(),
          l.name(),
          List.of(),
          Map.of());
    }
    em.flush();
    for (var o : model.objects()) {
      UUID cls = classes.get(o.name());
      db.update("insert into oc_object_key values (?,?,?,?)", cls, o.name(), o.key(), o.title());
      for (var s : o.sources()) {
        int dot = s.table().indexOf('.');
        db.update(
            "insert into oc_source_key values (?,?,?,?)",
            id(cls + ":" + s.table()),
            s.table().substring(0, dot),
            s.table().substring(dot + 1),
            s.column());
      }
    }
    for (var l : model.links()) {
      db.update(
          "insert into oc_link_mapping values (?,?,?,?,?,?,?,?,?,?,?)",
          id(domain + ":RELATIONSHIP:" + l.name()),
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

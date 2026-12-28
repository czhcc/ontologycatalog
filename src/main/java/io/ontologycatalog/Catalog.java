package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class Catalog {
  record Snapshot(long revision, boolean published, Model model) {}

  static class Conflict extends RuntimeException {}

  static class Missing extends RuntimeException {}

  private final JdbcTemplate db;
  private final EntityManager em;
  private final ObjectMapper json;
  private final MappingValidator validator;
  private final PageProjection projection;

  Catalog(
      JdbcTemplate db,
      EntityManager em,
      ObjectMapper json,
      MappingValidator validator,
      PageProjection projection) {
    this.db = db;
    this.em = em;
    this.json = json;
    this.validator = validator;
    this.projection = projection;
  }

  List<Map<String, Object>> domains() {
    return db.queryForList(
        """
        select d.domain_id as domain, max(r.revision) as revision,
               max(r.revision) filter (where r.published) as live
        from uc_domains d join oc_revision r on d.id=r.domain_id
        group by d.domain_id order by d.domain_id
        """);
  }

  List<Map<String, Object>> history(String domain) {
    return db.queryForList(
        """
        select r.revision,r.published,r.created_at from oc_revision r
        join uc_domains d on d.id=r.domain_id where d.domain_id=? order by r.revision desc
        """,
        domain);
  }

  Snapshot load(String domain, boolean live, Long version) {
    var rows =
        db.query(
            """
            select r.revision,r.published,r.model from oc_revision r
            join uc_domains d on d.id=r.domain_id where d.domain_id=?
              and (not ? or r.published) and (cast(? as bigint) is null or r.revision=?)
            order by r.revision desc limit 1
            """,
            (r, i) ->
                new Snapshot(
                    r.getLong(1), r.getBoolean(2), json.readValue(r.getString(3), Model.class)),
            domain,
            live,
            version,
            version);
    return rows.stream().findFirst().orElseThrow(Missing::new);
  }

  @Transactional
  public Snapshot save(Model model, long expected, boolean publish) {
    require(model != null, "缺少模型");
    MappingValidator.domain(model.domain());
    require(model.objects() != null && model.links() != null, "请提供 objects 和 links");
    for (var object : model.objects()) {
      require(
          object != null
              && object.sources() != null
              && object.properties() != null
              && object.sources().stream().noneMatch(Objects::isNull)
              && object.properties().stream().noneMatch(Objects::isNull),
          "对象需提供 sources 和 properties，数组元素不能为空");
    }
    require(model.links().stream().noneMatch(Objects::isNull), "关系定义不能为空");
    if (publish) validator.check(model);
    // Serialize even the first two writes to a previously unseen domain.
    db.query("select pg_advisory_xact_lock(hashtext(?))", (rs, i) -> true, model.domain());
    DomainDAO domain =
        em.createQuery("from DomainDAO where domainId=:name", DomainDAO.class)
            .setParameter("name", model.domain())
            .getSingleResultOrNull();
    Date now = new Date();
    if (domain == null) {
      domain = new DomainDAO();
      domain.setDomainId(model.domain());
      domain.setTagKey(model.domain());
      domain.setDraft(true);
      domain.setCreateTime(now);
      domain.setUpdateTime(now);
      em.persist(domain);
      em.flush();
    }
    Long revision =
        db.queryForObject(
            "select coalesce(max(revision),0) from oc_revision where domain_id=?",
            Long.class,
            domain.getId());
    if (revision != expected) throw new Conflict();
    domain.setUpdateTime(now);
    if (publish) {
      domain.setDraft(false);
      domain.setDescription(model.description());
      projection.replace(domain.getId(), model, now);
    }
    db.update(
        "insert into oc_revision(domain_id,revision,published,model) values (?,?,?,?)",
        domain.getId(),
        revision + 1,
        publish,
        json.writeValueAsString(model));
    return new Snapshot(revision + 1, publish, model);
  }
}

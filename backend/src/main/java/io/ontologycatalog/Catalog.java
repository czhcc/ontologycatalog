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
  private final Identities ids;
  private final PageProjection projection;

  Catalog(
      JdbcTemplate db,
      EntityManager em,
      ObjectMapper json,
      MappingValidator validator,
      PageProjection projection,
      Identities ids) {
    this.ids = ids;
    this.db = db;
    this.em = em;
    this.json = json;
    this.validator = validator;
    this.projection = projection;
  }

  List<Map<String, Object>> domains() {
    return db
        .queryForList(
            """
select d.domain_id as domain,d.tag_key,d.subtitle,d.description,d.icon_name,d.icon_color,d.draft, max(r.revision) as revision,
       max(r.revision) filter (where r.published) as live
from uc_domains d join oc_revision r on d.id=r.domain_id
group by d.domain_id,d.tag_key,d.subtitle,d.description,d.icon_name,d.icon_color,d.draft order by d.domain_id
""")
        .stream()
        .filter(d -> Access.me().can((String) d.get("domain"), 1))
        .toList();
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
            select r.revision,r.published,r.model,d.id from oc_revision r
            join uc_domains d on d.id=r.domain_id where d.domain_id=?
              and (not ? or r.published) and (cast(? as bigint) is null or r.revision=?)
            order by r.revision desc limit 1
            """,
            (r, i) ->
                new Snapshot(
                    r.getLong(1),
                    r.getBoolean(2),
                    ids.assign(
                        r.getObject(4, UUID.class),
                        json.readValue(r.getString(3), Model.class),
                        null,
                        true)),
            domain,
            live,
            version,
            version);
    return rows.stream().findFirst().orElseThrow(Missing::new);
  }

  @Transactional
  public Snapshot save(Model input, long expected, boolean publish) {
    Model model = input;
    require(model != null, "缺少模型");
    KnowledgeRules.domain(model);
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
    ids.lock();
    for (String code : Postgres.codes(model.objects(), model.links()))
      if (!code.equals("default"))
        require(
            db.queryForObject(
                    "select count(*) from oc_business_source where code=?", Integer.class, code)
                == 1,
            "引用了未登记的数据源 " + code);
    DomainDAO domain =
        em.createQuery("from DomainDAO where domainId=:name", DomainDAO.class)
            .setParameter("name", model.domain())
            .getSingleResultOrNull();
    Date now = new Date();
    String tag =
        model.tagKey() == null
            ? (domain == null ? model.domain() : domain.getTagKey())
            : model.tagKey();
    require(
        db.queryForObject(
                "select count(*) from uc_domains where tag_key=? and domain_id<>?",
                Integer.class,
                tag,
                model.domain())
            == 0,
        "标签键已被其他领域绑定");
    if (domain == null) {
      domain = new DomainDAO();
      domain.setDomainId(model.domain());
      domain.setTagKey(tag);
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
    Model prev = revision == 0 ? null : load(model.domain(), false, null).model();
    model = ids.assign(domain.getId(), model, prev, false);
    if (model.tagKey() == null)
      model =
          new Model(
              model.domain(),
              model.description(),
              model.objects(),
              model.links(),
              model.subtitle(),
              tag,
              model.iconName(),
              model.iconColor());
    domain.setUpdateTime(now);
    if (publish || domain.isDraft()) {
      domain.setTagKey(tag);
      domain.setDescription(model.description());
      domain.setIconName(model.iconName());
      domain.setIconColor(model.iconColor());
      domain.setSubtitle(model.subtitle());
    }
    if (publish) {
      Model online = domain.isDraft() ? null : load(model.domain(), true, null).model();
      domain.setDraft(false);
      projection.replace(domain.getId(), model, online, now);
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

package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class KnowledgeSources {
  private final JdbcTemplate db;

  KnowledgeSources(JdbcTemplate db) {
    this.db = db;
  }

  record Source(
      UUID id,
      String name,
      String description,
      String kind,
      String domain,
      String baseUrl,
      boolean enabled,
      Long revision,
      Long count,
      String dataSource) {
    public Source {
      if (MappingValidator.blank(dataSource)) dataSource = "default";
    }

    Source(
        UUID id,
        String name,
        String description,
        String kind,
        String domain,
        String baseUrl,
        boolean enabled,
        Long revision,
        Long count) {
      this(id, name, description, kind, domain, baseUrl, enabled, revision, count, "default");
    }
  }

  static final String SELECT =
      """
      select s.id,s.display_name,s.description,c.kind,d.domain_id,c.base_url,c.enabled,c.revision,
      (select count(*) from uc_snippets n where n.source_id=s.id),c.data_source
      from uc_knowledge_sources s join oc_source_config c on c.source_id=s.id
      left join uc_domains d on d.id=c.domain_id
      """;

  private List<Source> read(String suffix, Object... args) {
    return db.query(
        SELECT + suffix,
        (r, i) ->
            new Source(
                r.getObject(1, UUID.class),
                r.getString(2),
                r.getString(3),
                r.getString(4),
                r.getString(5),
                r.getString(6),
                r.getBoolean(7),
                r.getLong(8),
                r.getLong(9),
                r.getString(10)),
        args);
  }

  List<Source> list() {
    return read(" order by s.create_time desc");
  }

  Source get(UUID id) {
    return read(" where s.id=?", id).stream().findFirst().orElseThrow(Catalog.Missing::new);
  }

  Source lock(UUID id) {
    if (db.queryForList("select id from uc_knowledge_sources where id=? for update", id).isEmpty())
      throw new Catalog.Missing();
    return get(id);
  }

  private void check(UUID id, long expected) {
    if (lock(id).revision().longValue() != expected) throw new Catalog.Conflict();
    require(
        db.queryForObject(
                "select count(*) from uc_knowledge_sync_runs where source_id=? and state='RUNNING'"
                    + " and coalesce(last_merge_time,create_time)>?",
                Integer.class,
                id,
                new java.util.Date(System.currentTimeMillis() - 86400000))
            == 0,
        "请先结束当前同步任务");
  }

  @Transactional
  public Source save(UUID id, Source input) {
    MappingValidator.label(input.name());
    require(
        input.kind() != null
            && Set.of("MARKDOWN", "CSV_GLOSSARY", "POSTGRES_METADATA", "API")
                .contains(input.kind()),
        "未知连接器");
    require(input.description() == null || input.description().length() <= 4096, "描述过长");
    String url = MappingValidator.blank(input.baseUrl()) ? null : input.baseUrl().strip();
    if (url != null)
      KnowledgeRules.checkNotes(
          "DEFAULT",
          new Notes(null, null, null, null, List.of(new Ref("SOURCE", null, url, null)), null));
    UUID domain =
        MappingValidator.blank(input.domain())
            ? null
            : db
                .queryForList(
                    "select id from uc_domains where domain_id=?", UUID.class, input.domain())
                .stream()
                .findFirst()
                .orElseThrow(() -> invalid("领域不存在"));
    String code =
        "POSTGRES_METADATA".equals(input.kind()) && !MappingValidator.blank(input.dataSource())
            ? input.dataSource()
            : "default";
    db.queryForObject("select id from oc_write_lock where id=1 for update", Integer.class);
    if (input.enabled() && !code.equals("default"))
      require(
          db.queryForObject(
                  "select count(*) from oc_business_source where code=? and enabled",
                  Integer.class,
                  code)
              == 1,
          "业务数据源不存在或已停用");
    if (id == null) {
      id = UUID.randomUUID();
      db.update(
          "insert into uc_knowledge_sources(id,display_name,description,create_time,update_time)"
              + " values(?,?,?,current_timestamp,current_timestamp)",
          id,
          input.name(),
          input.description());
      db.update(
          "insert into oc_source_config values(?,?,?,?,?,1,?)",
          id,
          input.kind(),
          input.enabled(),
          domain,
          url,
          code);
    } else {
      require(input.revision() != null, "需要版本号");
      check(id, input.revision());
      require(code.equals(get(id).dataSource()), "不能切换已有知识源的业务库，请新建知识源");
      require(input.kind().equals(get(id).kind()), "不能更改连接器类型");
      db.update(
          "update uc_knowledge_sources set"
              + " display_name=?,description=?,update_time=current_timestamp where id=?",
          input.name(),
          input.description(),
          id);
      db.update(
          "update oc_source_config set"
              + " enabled=?,domain_id=?,base_url=?,data_source=?,revision=revision+1 where"
              + " source_id=?",
          input.enabled(),
          domain,
          url,
          code,
          id);
    }
    return get(id);
  }

  @Transactional
  public void delete(UUID id, long expected) {
    check(id, expected);
    db.update("delete from uc_knowledge_sources where id=?", id);
  }
}

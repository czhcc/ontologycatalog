package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import com.fasterxml.jackson.annotation.*;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/** Admin only (Boundaries). The legacy environment connection is never persisted here. */
@RestController
@RequestMapping("/api/data-sources")
class DataSources implements ApplicationRunner {
  record Input(
      String code,
      String name,
      @JsonAlias("driver") String databaseType,
      String driverClassName,
      String jdbcUrl,
      @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String host,
      @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) Integer port,
      @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String database,
      String username,
      @com.fasterxml.jackson.annotation.JsonProperty(
              access = com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
          String password,
      List<String> schemas,
      int poolSize,
      boolean enabled,
      long revision) {
    // Accept V15 PostgreSQL payloads, but never combine two connection descriptions.
    public Input {
      if (host != null || port != null && port != 0 || database != null) {
        require(
            "POSTGRESQL".equals(databaseType)
                && jdbcUrl == null
                && host != null
                && port != null
                && database != null
                && host.matches("[a-zA-Z0-9.-]+")
                && database.matches("[\\p{L}0-9_-]+"),
            "请使用一个完整 JDBC URL");
        jdbcUrl = "jdbc:postgresql://" + host + ":" + port + "/" + database;
      }
      if (schemas == null) schemas = List.of();
    }

    @Override
    public String toString() {
      return "Business source " + code;
    }
  }

  record Status(Input config, boolean managed, String state, long tables) {}

  record Probe(List<String> schemas, long tables) {}

  private record Saved(Input config, String ciphertext) {}

  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final Identities ids;
  private final SourceSecrets secrets;
  private final Postgres pg;
  private final JdbcDrivers registry;
  private final Map<String, BusinessAdapter> adapters = new HashMap<>();

  DataSources(
      JdbcTemplate db,
      TransactionTemplate tx,
      Identities ids,
      SourceSecrets secrets,
      Postgres pg,
      JdbcDrivers registry,
      List<BusinessAdapter> drivers) {
    this.registry = registry;
    this.db = db;
    this.tx = tx;
    this.ids = ids;
    this.secrets = secrets;
    this.pg = pg;
    for (var d : drivers) adapters.put(d.driver(), d);
  }

  private List<Saved> saved() {
    return db.query(
        "select * from oc_business_source order by code",
        (r, i) ->
            new Saved(
                new Input(
                    r.getString("code"),
                    r.getString("display_name"),
                    r.getString("database_type"),
                    r.getString("driver_class_name"),
                    r.getString("jdbc_url"),
                    null,
                    null,
                    null,
                    r.getString("login_name"),
                    null,
                    List.of(r.getString("allowed_schemas").split(",")),
                    r.getInt("pool_size"),
                    r.getBoolean("enabled"),
                    r.getLong("revision")),
                r.getString("encrypted_password")));
  }

  public void run(ApplicationArguments args) {
    for (var s : saved()) install(s);
  }

  private void install(Saved s) {
    Input x = s.config;
    pg.replace(x.code, x.enabled ? () -> open(x, secrets.open(x.code, s.ciphertext)) : null);
  }

  private BusinessAdapter.Session open(Input x, String password) {
    var type = registry.resolve(x.databaseType, x.driverClassName, x.jdbcUrl, true);
    var adapter = adapters.get(x.databaseType);
    if (adapter != null)
      return adapter.open(x.code, x.jdbcUrl, x.username, password, x.schemas, x.poolSize);
    return new JdbcReader(
        x.databaseType,
        type.driverClassName(),
        x.code,
        x.jdbcUrl,
        x.username,
        password,
        x.schemas,
        x.poolSize);
  }

  private long count(List<Postgres.Field> fields) {
    return fields.stream().map(Postgres.Field::table).distinct().count();
  }

  private Status status(Input x, boolean managed) {
    if (!x.enabled) return new Status(x, managed, "DISABLED", 0);
    try {
      return new Status(x, managed, "ONLINE", count(pg.fields(Set.of(x.code))));
    } catch (RuntimeException unavailable) {
      return new Status(x, managed, "OFFLINE", 0);
    }
  }

  @GetMapping("/types")
  List<JdbcDrivers.Type> types() {
    return registry.types();
  }

  @GetMapping
  List<Status> list() {
    List<Status> out = new ArrayList<>();
    if (!pg.legacy.isEmpty())
      out.add(
          status(
              new Input(
                  "default",
                  "默认业务库",
                  "POSTGRESQL",
                  "org.postgresql.Driver",
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  pg.legacy,
                  5,
                  true,
                  0),
              false));
    for (var s : saved()) out.add(status(s.config, true));
    return out;
  }

  private Saved current(String code) {
    return saved().stream().filter(s -> s.config.code.equals(code)).findFirst().orElse(null);
  }

  private String validate(Input x, Saved previous, boolean testing) {
    require(
        x.code != null && x.code.matches("[a-z][a-z0-9_-]{0,31}") && !x.code.equals("default"),
        "编码须为小写字母开头的 1–32 位英文、数字、横线或下划线，default 为保留编码");
    registry.resolve(x.databaseType, x.driverClassName, x.jdbcUrl, testing || x.enabled);
    require(x.name != null && !x.name.isBlank() && x.name.length() <= 128, "请填写数据源名称");
    require(x.username != null && !x.username.isBlank() && x.username.length() <= 128, "请填写数据库用户名");
    require(x.poolSize >= 1 && x.poolSize <= 32, "连接池大小须为 1–32");
    require(
        x.schemas != null
            && (testing || !x.schemas.isEmpty())
            && x.schemas.size() <= 128
            && new HashSet<>(x.schemas).size() == x.schemas.size()
            && x.schemas.stream()
                .allMatch(
                    ns ->
                        JdbcMetadata.safe(ns)
                            && (!"POSTGRESQL".equals(x.databaseType)
                                || !ns.startsWith("pg_") && !ns.equals("information_schema"))),
        "请指定可读的业务 Schema");
    if (x.password != null && !x.password.isEmpty()) {
      require(x.password.length() <= 4096, "密码过长");
      return x.password;
    }
    require(previous != null && x.revision == previous.config.revision, "请填写数据库密码");
    var p = previous.config;
    require(
        p.databaseType.equals(x.databaseType)
            && p.jdbcUrl.equals(x.jdbcUrl)
            && p.driverClassName.equals(
                registry
                    .resolve(x.databaseType, x.driverClassName, x.jdbcUrl, false)
                    .driverClassName())
            && p.username.equals(x.username),
        "变更连接地址或账号后请重新填写密码");
    return secrets.open(x.code, previous.ciphertext);
  }

  private Probe probe(Input x, String password) {
    try (var session = open(x, password)) {
      var available = session.available();
      require(available.containsAll(x.schemas), "指定的 Schema 或 Catalog 不存在或不可访问");
      return new Probe(available, count(session.fields()));
    } catch (IllegalArgumentException invalid) {
      throw invalid;
    } catch (RuntimeException unavailable) {
      throw invalid("连接测试失败，请检查 JDBC URL、账号和访问权限");
    }
  }

  @PostMapping("/test")
  Probe test(@RequestBody Input x) {
    return probe(x, validate(x, current(x.code), true));
  }

  @PostMapping
  void create(@RequestBody Input x) {
    save(x, true);
  }

  @PutMapping("/{code}")
  void update(@PathVariable String code, @RequestBody Input x) {
    require(code.equals(x.code), "编码不可修改");
    save(x, false);
  }

  private synchronized void save(Input x, boolean create) {
    var before = current(x.code);
    if (create
        ? before != null || x.revision != 0
        : before == null || x.revision != before.config.revision) throw new Catalog.Conflict();
    if (before != null && !before.config.databaseType.equals(x.databaseType))
      throw invalid("已有连接不可更改数据库类型，请新建数据源");
    var type = registry.resolve(x.databaseType, x.driverClassName, x.jdbcUrl, x.enabled);
    String password = validate(x, before, false);
    if (x.enabled) probe(x, password);
    String encrypted = secrets.seal(x.code, password);
    tx.executeWithoutResult(
        t -> {
          ids.lock();
          if (create)
            db.update(
                "insert into"
                    + " oc_business_source(code,display_name,database_type,driver_class_name,jdbc_url,login_name,encrypted_password,allowed_schemas,pool_size,enabled,revision)"
                    + " values(?,?,?,?,?,?,?,?,?,?,1)",
                x.code,
                x.name,
                x.databaseType,
                type.driverClassName(),
                x.jdbcUrl,
                x.username,
                encrypted,
                String.join(",", x.schemas),
                x.poolSize,
                x.enabled);
          else if (db.update(
                  "update oc_business_source set"
                      + " display_name=?,database_type=?,driver_class_name=?,jdbc_url=?,login_name=?,encrypted_password=?,allowed_schemas=?,pool_size=?,enabled=?,revision=revision+1"
                      + " where code=? and revision=?",
                  x.name,
                  x.databaseType,
                  type.driverClassName(),
                  x.jdbcUrl,
                  x.username,
                  encrypted,
                  String.join(",", x.schemas),
                  x.poolSize,
                  x.enabled,
                  x.code,
                  x.revision)
              != 1) throw new Catalog.Conflict();
        });
    install(current(x.code));
  }

  @DeleteMapping("/{code}")
  synchronized void delete(@PathVariable String code, @RequestParam long expected) {
    require(current(code) != null, "只能删除已登记的业务数据源");
    tx.executeWithoutResult(
        t -> {
          ids.lock();
          for (String pair :
              List.of(
                  "oc_asset_grant asset",
                  "oc_asset_tag asset_name",
                  "uc_page_asset_links table_name",
                  "uc_snippet_asset_links table_name")) {
            var tokens = pair.split(" ");
            require(
                db.queryForObject(
                        "select count(*) from "
                            + tokens[0]
                            + " where position(? in "
                            + tokens[1]
                            + ")=1",
                        Integer.class,
                        code + ":")
                    == 0,
                "存在资产关联、标签或权限，请先解除引用");
          }
          for (String pair : List.of("oc_revision model", "oc_page_revision content")) {
            var tokens = pair.split(" ");
            require(
                db.queryForObject(
                        "select count(*) from "
                            + tokens[0]
                            + " where position(? in "
                            + tokens[1]
                            + ")>0",
                        Integer.class,
                        "\"table\":\"" + code + ":")
                    == 0,
                "模型或页面历史版本仍有引用，请改为停用");
          }
          require(
              db.queryForObject(
                      "select count(*) from oc_source_config where data_source=?",
                      Integer.class,
                      code)
                  == 0,
              "知识源仍在使用此连接");
          if (db.update(
                  "delete from oc_business_source where code=? and revision=?", code, expected)
              != 1) throw new Catalog.Conflict();
        });
    pg.replace(code, null);
  }
}

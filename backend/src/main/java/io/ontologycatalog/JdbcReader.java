package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import com.zaxxer.hikari.*;
import java.util.*;
import org.springframework.jdbc.core.*;

/** Shared pool lifecycle. Generic drivers discover tables via DatabaseMetaData. */
class JdbcReader implements BusinessAdapter.Session {
  private final HikariDataSource pool;
  final List<String> schemas;
  final JdbcTemplate sql;
  private final JdbcTemplate rows;
  private final String type;

  JdbcReader(
      String type,
      String driver,
      String code,
      String url,
      String user,
      String password,
      List<String> schemas,
      int size) {
    this.type = type;
    this.schemas = schemas;
    var config = new HikariConfig();
    config.setPoolName("oc-business-" + code);
    config.setDriverClassName(driver);
    config.setJdbcUrl(url);
    config.setUsername(user);
    config.setPassword(password);
    config.setMaximumPoolSize(size);
    config.setMinimumIdle(0);
    config.setConnectionTimeout(5000);
    config.setReadOnly(true);
    config.setInitializationFailTimeout(-1);
    if ("POSTGRESQL".equals(type)) {
      config.addDataSourceProperty("connectTimeout", "4");
      config.addDataSourceProperty("socketTimeout", "25");
      config.addDataSourceProperty("readOnlyMode", "always");
      config.setConnectionInitSql("SET search_path TO pg_catalog");
    }
    pool = new HikariDataSource(config);
    sql = new JdbcTemplate(pool);
    sql.setQueryTimeout(20);
    rows = new JdbcTemplate(pool);
    rows.setQueryTimeout(20);
    rows.setMaxRows(FederatedQueries.MAX + 1);
  }

  public void close() {
    pool.close();
  }

  private boolean catalogs() {
    return type.equals("MYSQL") || type.equals("MARIADB");
  }

  public List<String> available() {
    return sql.execute(
        (ConnectionCallback<List<String>>) c -> JdbcMetadata.names(c.getMetaData(), catalogs()));
  }

  public List<GenerationMetadata.Table> metadata() {
    return sql.execute(
        (ConnectionCallback<List<GenerationMetadata.Table>>)
            c -> JdbcMetadata.read(c, catalogs(), schemas, this::identifier));
  }

  public List<Postgres.Field> fields() {
    List<Postgres.Field> out = new ArrayList<>();
    for (var t : metadata())
      for (var f : t.columns())
        out.add(new Postgres.Field(t.table(), f.column(), f.type(), f.key(), f.comment()));
    return out;
  }

  public String identifier(String name) {
    return catalogs() ? "`" + name.replace("`", "``") + "`" : Postgres.quote(name);
  }

  public String text(String name) {
    String target =
        switch (type) {
          case "MYSQL", "MARIADB" -> "char";
          case "ORACLE" -> "varchar2(4000)";
          case "SQLSERVER" -> "nvarchar(max)";
          default -> "varchar";
        };
    return "cast(" + identifier(name) + " as " + target + ")";
  }

  public String table(String path) {
    int dot = path.indexOf('.');
    require(dot > 0 && schemas.contains(path.substring(0, dot)), "数据表不在允许的 Schema 中");
    return identifier(path.substring(0, dot)) + "." + identifier(path.substring(dot + 1));
  }

  List<List<String>> sample(String path, List<String> columns, int limit) {
    var projection = String.join(",", columns.stream().map(this::identifier).toList());
    String statement = "select " + projection + " from " + table(path);
    return sql.query(
        con -> {
          var ps = con.prepareStatement(statement);
          ps.setMaxRows(limit);
          return ps;
        },
        (rs, i) -> {
          var row = new ArrayList<String>();
          for (int n = 1; n <= columns.size(); n++) row.add(rs.getString(n));
          return row;
        });
  }

  public List<Map<String, Object>> query(String statement, Object... params) {
    return rows.queryForList(statement, params);
  }
}

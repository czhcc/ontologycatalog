package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class Postgres implements FieldCatalog {
  private final HikariDataSource pool;
  private final List<String> schemas;
  private final JdbcTemplate sql;

  Postgres(
      @Value("${oc.source.url}") String url,
      @Value("${oc.source.username}") String user,
      @Value("${oc.source.password}") String password,
      @Value("${oc.source.schemas}") String allowed) {
    if (url.isBlank()) {
      pool = null;
      sql = null;
      schemas = List.of();
      return;
    }
    require(url.startsWith("jdbc:postgresql:"), "业务源必须为 PostgreSQL");
    schemas =
        Arrays.stream(allowed.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
    require(!schemas.isEmpty(), "请配置业务 schema");
    HikariConfig config = new HikariConfig();
    config.setPoolName("oc-business-reader");
    config.setJdbcUrl(url);
    config.setUsername(user);
    config.setPassword(password);
    config.setMaximumPoolSize(5);
    config.setMinimumIdle(0);
    config.setConnectionTimeout(5000);
    config.setReadOnly(true);
    config.setInitializationFailTimeout(-1);
    config.setConnectionInitSql("SET search_path TO pg_catalog");
    pool = new HikariDataSource(config);
    sql = new JdbcTemplate(pool);
    sql.setQueryTimeout(20);
  }

  @PreDestroy
  void close() {
    if (pool != null) pool.close();
  }

  record Field(String table, String column, String type, boolean key, String comment) {}

  public List<Field> fields() {
    if (sql == null) return List.of();
    return sql.query(
        """
        SELECT n.nspname, c.relname, a.attname, t.typname,
          a.attnotnull AND EXISTS (
            SELECT FROM pg_index i WHERE i.indrelid=c.oid AND i.indisunique
              AND i.indisvalid AND i.indpred IS NULL AND i.indnkeyatts=1
              AND i.indkey[0]=a.attnum
          ), col_description(c.oid, a.attnum)
        FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
        JOIN pg_attribute a ON a.attrelid=c.oid
        JOIN pg_type t ON t.oid=a.atttypid
        WHERE c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped
          AND n.nspname = ANY(string_to_array(?, ','))
          AND has_schema_privilege(n.oid,'USAGE') AND has_table_privilege(c.oid,'SELECT')
          AND position('.' in c.relname)=0 AND position('.' in n.nspname)=0
        ORDER BY n.nspname,c.relname,a.attnum
        """,
        (r, i) ->
            new Field(
                r.getString(1) + "." + r.getString(2),
                r.getString(3),
                r.getString(4),
                r.getBoolean(5),
                r.getString(6)),
        String.join(",", schemas));
  }

  List<String> schemas() {
    return schemas;
  }

  List<Map<String, Object>> query(String statement, Object... params) {
    return sql.queryForList(statement, params);
  }

  static String quote(String name) {
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }

  String table(String path) {
    int dot = path.indexOf('.');
    require(dot > 0 && schemas.contains(path.substring(0, dot)), "数据表不在允许的 schema 中");
    return quote(path.substring(0, dot)) + "." + quote(path.substring(dot + 1));
  }
}

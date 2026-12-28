package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static io.ontologycatalog.Postgres.quote;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.ontologycatalog.Postgres.Field;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class PostgresAdapter implements BusinessAdapter {
  public String driver() {
    return "POSTGRESQL";
  }

  public String url(String host, int port, String db) {
    return "jdbc:postgresql://" + host + ":" + port + "/" + db;
  }

  public Session open(
      String code, String url, String user, String password, List<String> schemas, int size) {
    return new Reader(code, url, user, password, schemas, size);
  }

  private static final class Reader implements Session {
    private final HikariDataSource pool;
    private final List<String> schemas;
    private final JdbcTemplate sql;

    Reader(String code, String url, String user, String password, List<String> schemas, int size) {
      this.schemas = schemas;
      require(url.startsWith("jdbc:postgresql:"), "业务源必须为 PostgreSQL");
      HikariConfig config = new HikariConfig();
      config.setPoolName("oc-business-" + code);
      config.setJdbcUrl(url);
      config.setUsername(user);
      config.setPassword(password);
      config.setMaximumPoolSize(size);
      config.addDataSourceProperty("connectTimeout", "4");
      config.addDataSourceProperty("socketTimeout", "25");
      config.addDataSourceProperty("readOnlyMode", "always");
      config.setMinimumIdle(0);
      config.setConnectionTimeout(5000);
      config.setReadOnly(true);
      config.setInitializationFailTimeout(-1);
      config.setConnectionInitSql("SET search_path TO pg_catalog");
      pool = new HikariDataSource(config);
      sql = new JdbcTemplate(pool);
      sql.setQueryTimeout(20);
    }

    public void close() {
      pool.close();
    }

    public List<String> available() {
      return sql.queryForList(
          "select nspname from pg_namespace where has_schema_privilege(oid,'USAGE') and nspname !~"
              + " '^pg_' and nspname <> 'information_schema' and nspname !~ '[.,:*]' order by 1",
          String.class);
    }

    public List<GenerationMetadata.Table> metadata() {
      return GenerationMetadata.inspect(this, schemas);
    }

    public List<Field> fields() {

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
            AND c.relname !~ '[.:]' AND n.nspname !~ '[.:*]'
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

    public List<Map<String, Object>> query(String statement, Object... params) {
      return sql.queryForList(statement, params);
    }

    public String table(String path) {
      int dot = path.indexOf('.');
      require(dot > 0 && schemas.contains(path.substring(0, dot)), "数据表不在允许的 schema 中");
      return quote(path.substring(0, dot)) + "." + quote(path.substring(dot + 1));
    }
  }
}

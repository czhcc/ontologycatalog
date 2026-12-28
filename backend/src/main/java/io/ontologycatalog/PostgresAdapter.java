package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import io.ontologycatalog.Postgres.Field;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
final class PostgresAdapter implements BusinessAdapter {
  public String driver() {
    return "POSTGRESQL";
  }

  public Session open(
      String code, String url, String user, String password, List<String> schemas, int size) {
    return new Reader(code, url, user, password, schemas, size);
  }

  private static final class Reader extends JdbcReader {
    Reader(String code, String url, String user, String password, List<String> schemas, int size) {
      super("POSTGRESQL", "org.postgresql.Driver", code, url, user, password, schemas, size);
    }

    public boolean nativeJoins() {
      return true;
    }

    public String text(String name) {
      return identifier(name) + "::text";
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
  }
}

package io.ontologycatalog;

import java.util.*;
import org.springframework.stereotype.Component;

/** Additional metadata for the wizard only. Keep the runtime query path unchanged. */
@Component
class GenerationMetadata {
  private final Postgres pg;

  GenerationMetadata(Postgres pg) {
    this.pg = pg;
  }

  record Column(String column, String type, boolean key, String comment, String logical) {}

  record Index(
      String name, boolean primaryKey, boolean uniqueKey, boolean partial, List<String> columns) {}

  record Foreign(String name, List<String> columns, String target, List<String> targetColumns) {}

  record Table(
      String table,
      String comment,
      List<Column> columns,
      List<Index> indexes,
      List<Foreign> foreignKeys) {
    Column field(String name) {
      return columns.stream()
          .filter(c -> c.column.equals(name))
          .findFirst()
          .orElseThrow(() -> Model.invalid("字段不存在 " + table + "." + name));
    }

    List<Column> keys() {
      return columns.stream().filter(Column::key).toList();
    }
  }

  private static final tools.jackson.databind.ObjectMapper JSON =
      new tools.jackson.databind.ObjectMapper();

  private static List<String> strings(Object a) {
    return Arrays.asList(JSON.readValue((String) a, String[].class));
  }

  private static String logical(String type) {
    try {
      return MappingValidator.logicalType(type);
    } catch (IllegalArgumentException unsupported) {
      return null;
    }
  }

  List<Table> read() {
    return pg.collect(null, GenerationMetadata::qualified);
  }

  List<Table> read(String code) {
    return pg.collect(Set.of(code == null ? "default" : code), GenerationMetadata::qualified);
  }

  private static List<Table> qualified(String code, BusinessAdapter.Session session) {
    return session.metadata().stream()
        .map(
            t ->
                new Table(
                    Postgres.path(code, t.table()),
                    t.comment(),
                    t.columns(),
                    t.indexes(),
                    t.foreignKeys().stream()
                        .map(
                            f ->
                                new Foreign(
                                    f.name(),
                                    f.columns(),
                                    Postgres.path(code, f.target()),
                                    f.targetColumns()))
                        .toList()))
        .toList();
  }

  static List<Table> inspect(BusinessAdapter.Session pg, List<String> schemas) {
    var fields = pg.fields();
    if (fields.isEmpty()) return List.of();
    Map<String, List<Column>> columns = new LinkedHashMap<>();
    for (var f : fields)
      columns
          .computeIfAbsent(f.table(), k -> new ArrayList<>())
          .add(
              new Column(
                  f.column(),
                  f.type(),
                  f.key() && MappingValidator.keyType(f.type()),
                  f.comment(),
                  logical(f.type())));
    var tables = new LinkedHashMap<String, Table>();
    // Keep schema filters, access checks and supported relation kinds identical to /tables.
    String relations =
        """
        with readable as (
          select c.oid, n.nspname||'.'||c.relname as path
          from pg_class c join pg_namespace n on c.relnamespace=n.oid
          where c.relkind in ('r','p') and n.nspname=any(string_to_array(?,','))
            and has_schema_privilege(n.oid,'USAGE') and has_table_privilege(c.oid,'SELECT')
            and position('.' in c.relname)=0 and position('.' in n.nspname)=0
        )
        """;
    String scope = String.join(",", schemas);
    for (var row :
        pg.query(
            relations
                + "select path,obj_description(oid,'pg_class') as note from readable order by path",
            scope)) {
      String path = (String) row.get("path");
      if (columns.containsKey(path))
        tables.put(
            path,
            new Table(
                path,
                (String) row.get("note"),
                columns.get(path),
                new ArrayList<>(),
                new ArrayList<>()));
    }
    for (var row :
        pg.query(
            relations
                + """
select r.path,c.relname,i.indisprimary,i.indisunique,i.indpred is not null as partial,
 array_to_json(array(select coalesce(a.attname::text,'(expression)') from unnest(i.indkey) with ordinality k(num,pos)
   left join pg_attribute a on a.attrelid=r.oid and a.attnum=k.num
   where k.pos<=i.indnkeyatts order by k.pos))::text as cols
from readable r join pg_index i on r.oid=i.indrelid join pg_class c on c.oid=i.indexrelid
where i.indisvalid order by r.path,i.indisprimary desc,c.relname
""",
            scope)) {
      Table t = tables.get(row.get("path"));
      if (t != null)
        t.indexes.add(
            new Index(
                (String) row.get("relname"),
                (boolean) row.get("indisprimary"),
                (boolean) row.get("indisunique"),
                (boolean) row.get("partial"),
                strings(row.get("cols"))));
    }
    for (var row :
        pg.query(
            relations
                + """
select s.path,d.path as dest,f.conname,
 array_to_json(array(select a.attname::text from unnest(f.conkey) with ordinality k(num,pos)
   join pg_attribute a on a.attrelid=s.oid and a.attnum=k.num order by k.pos))::text as cols,
 array_to_json(array(select a.attname::text from unnest(f.confkey) with ordinality k(num,pos)
   join pg_attribute a on a.attrelid=d.oid and a.attnum=k.num order by k.pos))::text as targets
from pg_constraint f join readable s on s.oid=f.conrelid join readable d on d.oid=f.confrelid
where f.contype='f' and f.convalidated order by s.path,f.conname
""",
            scope)) {
      Table t = tables.get(row.get("path"));
      if (t != null)
        t.foreignKeys.add(
            new Foreign(
                (String) row.get("conname"),
                strings(row.get("cols")),
                (String) row.get("dest"),
                strings(row.get("targets"))));
    }
    return List.copyOf(tables.values());
  }
}

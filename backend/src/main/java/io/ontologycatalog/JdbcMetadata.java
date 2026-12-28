package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;

import java.sql.*;
import java.util.*;

/** Use exact table identities even when the driver treats metadata names as LIKE patterns. */
final class JdbcMetadata {
  private JdbcMetadata() {}

  static boolean safe(String name) {
    return name != null && !name.isBlank() && name.matches("[^.,:*]{1,128}");
  }

  static boolean business(String name) {
    return safe(name)
        && !Set.of(
                "information_schema", "mysql", "sys", "performance_schema", "pg_catalog", "system")
            .contains(name.toLowerCase(Locale.ROOT));
  }

  static List<String> names(DatabaseMetaData db, boolean catalogs) throws SQLException {
    var names = new TreeSet<String>();
    try (var rs = catalogs ? db.getCatalogs() : db.getSchemas()) {
      while (rs.next()) {
        String s = rs.getString(1);
        if (business(s)) names.add(s);
      }
    }
    return List.copyOf(names);
  }

  private static String pattern(DatabaseMetaData db, String value) throws SQLException {
    if (value == null) return null;
    String escape = db.getSearchStringEscape();
    return escape == null || escape.isBlank()
        ? value
        : value
            .replace(escape, escape + escape)
            .replace("_", escape + "_")
            .replace("%", escape + "%");
  }

  private static String type(ResultSet r) throws SQLException {
    String name = r.getString("TYPE_NAME");
    if ("uuid".equalsIgnoreCase(name)) return "uuid";
    return switch (r.getInt("DATA_TYPE")) {
      case Types.TINYINT, Types.SMALLINT -> "int2";
      case Types.INTEGER -> "int4";
      case Types.BIGINT -> "int8";
      case Types.CHAR, Types.NCHAR -> "bpchar";
      case Types.VARCHAR, Types.NVARCHAR -> "varchar";
      case Types.LONGVARCHAR, Types.LONGNVARCHAR -> "text";
      case Types.NUMERIC, Types.DECIMAL -> "numeric";
      case Types.REAL -> "float4";
      case Types.FLOAT, Types.DOUBLE -> "float8";
      case Types.BIT, Types.BOOLEAN -> "bool";
      case Types.DATE -> "date";
      case Types.TIMESTAMP -> "timestamp";
      case Types.TIMESTAMP_WITH_TIMEZONE -> "timestamptz";
      default -> "jdbc:" + name;
    };
  }

  // Metadata visibility does not guarantee SELECT (e.g. H2 lists ungranted tables).
  private static boolean readable(Connection c, String table) throws SQLException {
    try (var statement = c.createStatement()) {
      statement.setQueryTimeout(10);
      try (var empty = statement.executeQuery("select * from " + table + " where 1=0")) {
        return empty.getMetaData().getColumnCount() > 0;
      }
    } catch (SQLException denied) {
      String state = denied.getSQLState();
      if (denied.getErrorCode() == 90096
          || denied.getErrorCode() == 1142
          || denied.getErrorCode() == 229
          || denied.getErrorCode() == 942
          || denied.getErrorCode() == 1031
          || "42501".equals(state)) return false;
      throw denied;
    }
  }

  static List<Table> read(
      Connection connection,
      boolean catalogs,
      List<String> schemas,
      java.util.function.Function<String, String> quote)
      throws SQLException {
    DatabaseMetaData db = connection.getMetaData();
    String catalog = connection.getCatalog();
    Map<String, Table> out = new TreeMap<>();
    for (String ns : schemas) {
      if (!business(ns)) continue;
      String cat = catalogs ? ns : catalog, schema = catalogs ? null : ns;
      Map<String, String> names = new TreeMap<>();
      try (var rs =
          db.getTables(cat, pattern(db, schema), "%", new String[] {"TABLE", "BASE TABLE"})) {
        while (rs.next()) {
          String name = rs.getString("TABLE_NAME");
          if (ns.equals(rs.getString(catalogs ? "TABLE_CAT" : "TABLE_SCHEM")) && safe(name))
            names.put(name, rs.getString("REMARKS"));
        }
      }
      for (var entry : names.entrySet()) {
        String table = entry.getKey(), path = ns + "." + table;
        if (!readable(connection, quote.apply(ns) + "." + quote.apply(table))) continue;
        var indexes = indexes(db, cat, schema, table);
        List<Column> columns = new ArrayList<>();
        try (var r = db.getColumns(cat, pattern(db, schema), pattern(db, table), "%")) {
          while (r.next()) {
            if (!table.equals(r.getString("TABLE_NAME"))
                || !ns.equals(r.getString(catalogs ? "TABLE_CAT" : "TABLE_SCHEM"))) continue;
            String col = r.getString("COLUMN_NAME"), type = type(r);
            boolean key =
                MappingValidator.keyType(type)
                    && r.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls
                    && indexes.stream()
                        .anyMatch(
                            i -> i.uniqueKey() && !i.partial() && i.columns().equals(List.of(col)));
            columns.add(new Column(col, type, key, r.getString("REMARKS"), logical(type)));
          }
        }
        if (!columns.isEmpty())
          out.put(
              path,
              new Table(
                  path,
                  entry.getValue(),
                  columns,
                  indexes,
                  foreign(db, cat, schema, table, catalogs)));
      }
    }
    return out.values().stream()
        .map(
            t ->
                new Table(
                    t.table(),
                    t.comment(),
                    t.columns(),
                    t.indexes(),
                    t.foreignKeys().stream().filter(f -> out.containsKey(f.target())).toList()))
        .toList();
  }

  private static List<Index> indexes(DatabaseMetaData db, String cat, String schema, String table)
      throws SQLException {
    List<Index> out = new ArrayList<>();
    var pk = new TreeMap<Integer, String>();
    String name = "PRIMARY";
    try (var r = db.getPrimaryKeys(cat, schema, table)) {
      while (r.next()) {
        pk.put(r.getInt("KEY_SEQ"), r.getString("COLUMN_NAME"));
        if (r.getString("PK_NAME") != null) name = r.getString("PK_NAME");
      }
    }
    if (!pk.isEmpty()) out.add(new Index(name, true, true, false, List.copyOf(pk.values())));
    var cols = new TreeMap<String, SortedMap<Integer, String>>();
    Set<String> ordinary = new HashSet<>(), partial = new HashSet<>();
    try (var r = db.getIndexInfo(cat, schema, table, false, true)) {
      while (r.next()) {
        String n = r.getString("INDEX_NAME");
        if (n == null
            || r.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic
            || !pk.isEmpty() && n.equals(name)) continue;
        if (r.getBoolean("NON_UNIQUE") || r.wasNull()) ordinary.add(n);
        if (r.getString("FILTER_CONDITION") != null) partial.add(n);
        cols.computeIfAbsent(n, k -> new TreeMap<>())
            .put(
                r.getInt("ORDINAL_POSITION"),
                Objects.requireNonNullElse(r.getString("COLUMN_NAME"), "(expression)"));
      }
    } catch (SQLFeatureNotSupportedException unsupported) {
      return out;
    }
    cols.forEach(
        (n, keys) ->
            out.add(
                new Index(
                    n,
                    false,
                    !ordinary.contains(n),
                    partial.contains(n),
                    List.copyOf(keys.values()))));
    return out;
  }

  private static List<Foreign> foreign(
      DatabaseMetaData db, String cat, String schema, String table, boolean catalogs)
      throws SQLException {
    Map<String, Foreign> out = new TreeMap<>();
    try (var r = db.getImportedKeys(cat, schema, table)) {
      while (r.next()) {
        String name = r.getString("FK_NAME");
        String ns = r.getString(catalogs ? "PKTABLE_CAT" : "PKTABLE_SCHEM");
        if (name == null || (!catalogs && !Objects.equals(cat, r.getString("PKTABLE_CAT"))))
          continue;
        String target = ns + "." + r.getString("PKTABLE_NAME");
        var fk =
            out.computeIfAbsent(
                name, n -> new Foreign(n, new ArrayList<>(), target, new ArrayList<>()));
        fk.columns().add(r.getString("FKCOLUMN_NAME"));
        fk.targetColumns().add(r.getString("PKCOLUMN_NAME"));
      }
    } catch (SQLFeatureNotSupportedException unsupported) {
      return List.of();
    }
    return List.copyOf(out.values());
  }
}

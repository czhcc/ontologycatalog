package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static io.ontologycatalog.Postgres.quote;

import io.ontologycatalog.ObjectQueries.Filter;
import java.util.*;
import org.springframework.stereotype.Component;

/** Cross-connection read plan. Work on keys first, fetch only the requested page of properties. */
@Component
final class FederatedQueries {
  static final int MAX = 10000;
  private final Postgres pg;

  FederatedQueries(Postgres pg) {
    this.pg = pg;
  }

  private static void bounded(int n) {
    require(n <= MAX, "跨库候选键超过 " + MAX + "，请缩小查询范围");
  }

  private static int compare(Object a, Object b) {
    if (a instanceof Number x && b instanceof Number y)
      return Long.compare(x.longValue(), y.longValue());
    return a.toString().compareTo(b.toString());
  }

  private static String within(String col, Collection<?> ids) {
    return quote(col)
        + "::text IN ("
        + String.join(",", Collections.nCopies(ids.size(), "?"))
        + ")";
  }

  private Set<String> matching(String table, String key, String column, String value) {
    var ids = new LinkedHashSet<String>();
    for (var r :
        pg.query(
            table,
            "select distinct "
                + quote(key)
                + " as k from "
                + pg.table(table)
                + " where "
                + quote(column)
                + "::text=? and "
                + quote(key)
                + " is not null limit "
                + (MAX + 1),
            value)) ids.add(r.get("k").toString());
    bounded(ids.size());
    return ids;
  }

  List<Map<String, Object>> list(
      ObjectType o,
      List<Filter> filters,
      boolean byId,
      Set<String> restricted,
      int limit,
      int offset) {
    Set<String> allowed = restricted;
    for (var f : filters) {
      String field = byId ? o.key() : f.property();
      require(field != null && f.value() != null, "property 和 value 需同时提供");
      Set<String> hits;
      if (field.equals(o.key())) hits = new HashSet<>(Set.of(f.value()));
      else {
        Property p = o.property(field);
        require(!MappingValidator.blank(p.table()), "未映射的属性无法过滤");
        Source src =
            o.sources().stream().filter(s -> s.table().equals(p.table())).findFirst().orElseThrow();
        hits = matching(p.table(), src.column(), p.column(), f.value());
      }
      if (allowed != null) hits.retainAll(allowed);
      allowed = hits;
    }
    if (allowed != null && allowed.isEmpty()) return List.of();
    Map<String, Object> keys = new HashMap<>();
    for (var s : o.sources()) {
      String sql =
          "select "
              + quote(s.column())
              + " as k from "
              + pg.table(s.table())
              + (allowed == null ? "" : " where " + within(s.column(), allowed))
              + " limit "
              + (MAX + 1);
      for (var row :
          pg.query(s.table(), sql, allowed == null ? new Object[0] : allowed.toArray())) {
        Object key = row.get("k");
        keys.put(key.toString(), key);
        bounded(keys.size());
      }
    }
    Map<String, Map<String, Object>> page = new LinkedHashMap<>();
    keys.values().stream()
        .sorted(FederatedQueries::compare)
        .skip(offset)
        .limit(limit)
        .forEach(
            k -> {
              Map<String, Object> row = new LinkedHashMap<>();
              row.put(o.key(), k);
              for (var p : o.properties())
                if (!MappingValidator.blank(p.table())) row.put(p.name(), null);
              page.put(k.toString(), row);
            });
    if (page.isEmpty()) return List.of();
    for (var s : o.sources()) {
      var cols = new StringJoiner(", ");
      for (Property p : o.properties())
        if (s.table().equals(p.table())) cols.add(quote(p.column()) + " AS " + quote(p.name()));
      if (cols.length() == 0) continue;
      String sql =
          "select "
              + quote(s.column())
              + " as "
              + quote(o.key())
              + ","
              + cols
              + " from "
              + pg.table(s.table())
              + " where "
              + within(s.column(), page.keySet());
      for (var row : pg.query(s.table(), sql, page.keySet().toArray()))
        page.get(row.get(o.key()).toString()).putAll(row);
    }
    return List.copyOf(page.values());
  }

  List<Map<String, Object>> traverse(
      Model m,
      Link l,
      ObjectType start,
      ObjectType target,
      boolean forward,
      String id,
      int limit,
      int offset) {
    var initial = list(start, List.of(), false, Set.of(id), 1, 0);
    if (initial.isEmpty()) return List.of();
    switch (l.method()) {
      case "FOREIGN_KEY":
        {
          if (!forward)
            return list(
                target, List.of(new Filter(l.foreignProperty(), id)), false, null, limit, offset);
          Object to = initial.getFirst().get(l.foreignProperty());
          return to == null
              ? List.of()
              : list(target, List.of(), false, Set.of(to.toString()), limit, offset);
        }
      case "JOIN_TABLE":
        {
          var ids =
              matching(
                  l.table(),
                  forward ? l.targetColumn() : l.sourceColumn(),
                  forward ? l.sourceColumn() : l.targetColumn(),
                  id);
          return list(target, List.of(), false, ids, limit, offset);
        }
      case "OBJECT_BACKED":
        {
          String from = m.link(forward ? l.sourceLink() : l.targetLink()).foreignProperty();
          String to = m.link(forward ? l.targetLink() : l.sourceLink()).foreignProperty();
          var edges =
              list(m.object(l.backing()), List.of(new Filter(from, id)), false, null, MAX, 0);
          Map<String, List<Map<String, Object>>> grouped = new HashMap<>();
          for (var e : edges)
            if (e.get(to) != null)
              grouped.computeIfAbsent(e.get(to).toString(), k -> new ArrayList<>()).add(e);
          var rows = new ArrayList<Map<String, Object>>();
          for (var dest : list(target, List.of(), false, grouped.keySet(), MAX, 0)) {
            for (var edge : grouped.get(dest.get(target.key()).toString())) {
              Map<String, Object> row = new LinkedHashMap<>(dest);
              row.put("$edge", edge);
              rows.add(row);
            }
          }
          return rows.stream().skip(offset).limit(limit).toList();
        }
      default:
        throw invalid("未知关系类型");
    }
  }
}

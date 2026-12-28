package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static io.ontologycatalog.Postgres.quote;

import java.util.*;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Compile only published mappings. Bind user values separately from identifiers. */
@Service
class ObjectQueries {
  private final Postgres pg;
  private final FederatedQueries federated;
  private final Catalog catalog;
  private final MappingValidator validator;

  private final ObjectMapper json;

  ObjectQueries(
      FederatedQueries federated,
      Postgres pg,
      Catalog catalog,
      MappingValidator validator,
      ObjectMapper json) {
    this.json = json;
    this.pg = pg;
    this.federated = federated;
    this.catalog = catalog;
    this.validator = validator;
  }

  record Result(long revision, String type, List<Map<String, Object>> rows) {}

  private String project(ObjectType object) {
    require(!object.sources().isEmpty(), object.label() + " 尚未绑定业务表，仅支持逻辑建模");
    var datasets = new StringJoiner(" FULL OUTER JOIN ");
    for (int i = 0; i < object.sources().size(); i++) {
      Source s = object.sources().get(i);
      StringJoiner columns = new StringJoiner(", ");
      columns.add(quote(s.column()) + " AS " + quote(object.key()));
      for (Property p : object.properties()) {
        if (s.table().equals(p.table())) columns.add(quote(p.column()) + " AS " + quote(p.name()));
      }
      datasets.add(
          "(SELECT "
              + columns
              + " FROM "
              + pg.table(s.table())
              + ") s"
              + i
              + (i == 0 ? "" : " USING (" + quote(object.key()) + ")"));
    }
    return "(SELECT * FROM " + datasets + ")";
  }

  private static void paging(int limit, int offset) {
    require(limit > 0 && limit <= 200 && offset >= 0, "limit 应为 1 到 200，offset 不能为负");
  }

  Result list(String domain, String type, String property, String value, int limit, int offset) {
    require((property == null) == (value == null), "property 和 value 需同时提供");
    return query(
        domain,
        type,
        property == null ? List.of() : List.of(new Filter(property, value)),
        limit,
        offset,
        false);
  }

  record Filter(String property, String value) {}

  Result query(
      String domain, String type, List<Filter> filters, int limit, int offset, boolean byId) {
    Access.me().read(domain);
    paging(limit, offset);
    var snapshot = catalog.load(domain, true, null);

    ObjectType o = snapshot.model().object(type);
    Access.me().object(o);
    return pg.reading(
        () -> {
          validator.check(new Model(domain, null, List.of(o), List.of()));
          if (pg.needsMerge(Postgres.codes(List.of(o), List.of())))
            return new Result(
                snapshot.revision(), type, federated.list(o, filters, byId, null, limit, offset));
          var params = new ArrayList<Object>();
          String statement = "SELECT * FROM " + project(o) + " obj";
          for (var filter : filters) {
            var property = byId ? o.key() : filter.property();
            var value = filter.value();
            require(property != null && value != null, "property 和 value 需同时提供");
            if (!o.key().equals(property))
              require(!MappingValidator.blank(o.property(property).table()), "未映射的属性无法过滤");
            statement +=
                (params.isEmpty() ? " WHERE obj." : " AND obj.") + quote(property) + "::text=?";
            params.add(value);
          }
          params.add(limit);
          params.add(offset);
          return new Result(
              snapshot.revision(),
              type,
              pg.query(
                  o.sources().getFirst().table(),
                  statement + " ORDER BY obj." + quote(o.key()) + " LIMIT ? OFFSET ?",
                  params.toArray()));
        });
  }

  Result traverse(String domain, String type, String name, String id, int limit, int offset) {
    Access.me().read(domain);
    paging(limit, offset);
    var snapshot = catalog.load(domain, true, null);
    Model m = snapshot.model();

    Link l =
        m.links().stream()
            .filter(x -> x.name().equals(name) || x.inverse().equals(name))
            .findFirst()
            .orElseThrow(() -> invalid("不存在此关系 " + name));
    require(!"LOGICAL".equals(l.method()), "逻辑关系尚未绑定物理映射");
    var links = new ArrayList<Link>();
    links.add(l);
    var names = new HashSet<>(List.of(l.from(), l.to()));
    if ("OBJECT_BACKED".equals(l.method())) {
      names.add(l.backing());
      links.add(m.link(l.sourceLink()));
      links.add(m.link(l.targetLink()));
    }
    names.forEach(n -> Access.me().object(m.object(n)));
    Access.check(Access.me().table(l.table()));
    return pg.reading(
        () -> {
          var sub =
              new Model(
                  domain,
                  null,
                  m.objects().stream().filter(o -> names.contains(o.name())).toList(),
                  links);
          validator.check(sub);
          boolean forward = l.name().equals(name);
          ObjectType left = m.object(l.from()), right = m.object(l.to());
          ObjectType start = forward ? left : right, target = forward ? right : left;
          require(start.name().equals(type), "关系方向与对象类型不匹配");
          if (pg.needsMerge(Postgres.codes(sub.objects(), links)))
            return new Result(
                snapshot.revision(),
                target.name(),
                federated.traverse(m, l, start, target, forward, id, limit, offset));
          String lk = "a." + quote(left.key()), rk = "b." + quote(right.key());
          String select = forward ? "b.*" : "a.*";
          String order = forward ? rk : lk;
          String join;
          switch (l.method()) {
            case "FOREIGN_KEY" ->
                join =
                    " JOIN " + project(right) + " b ON a." + quote(l.foreignProperty()) + "=" + rk;
            case "JOIN_TABLE" -> {
              String src = quote(l.sourceColumn()), dest = quote(l.targetColumn());
              join =
                  " JOIN (SELECT DISTINCT "
                      + src
                      + ","
                      + dest
                      + " FROM "
                      + pg.table(l.table())
                      + ") e ON "
                      + lk
                      + "=e."
                      + src
                      + " JOIN "
                      + project(right)
                      + " b ON e."
                      + dest
                      + "="
                      + rk;
            }
            case "OBJECT_BACKED" -> {
              ObjectType edge = m.object(l.backing());
              join =
                  " JOIN "
                      + project(edge)
                      + " e ON "
                      + lk
                      + "=e."
                      + quote(m.link(l.sourceLink()).foreignProperty())
                      + " JOIN "
                      + project(right)
                      + " b ON e."
                      + quote(m.link(l.targetLink()).foreignProperty())
                      + "="
                      + rk;
              select += ", to_jsonb(e)::text AS \"$edge\"";
              order += ",e." + quote(edge.key());
            }
            default -> throw invalid("未知关系类型");
          }
          String statement =
              "SELECT "
                  + select
                  + " FROM "
                  + project(left)
                  + " a"
                  + join
                  + " WHERE "
                  + (forward ? lk : rk)
                  + "::text=? ORDER BY "
                  + order
                  + " LIMIT ? OFFSET ?";
          var rows = pg.query(left.sources().getFirst().table(), statement, id, limit, offset);
          for (var row : rows) {
            row.computeIfPresent("$edge", (key, value) -> json.readTree(value.toString()));
          }
          return new Result(snapshot.revision(), target.name(), rows);
        });
  }
}

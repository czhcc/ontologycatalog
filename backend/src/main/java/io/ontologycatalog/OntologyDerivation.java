// Adapted from Unity Catalog ai/knowledge/.../generators/derive_ontology.py
// (Apache-2.0). Prefer declared PostgreSQL constraints to lexical guesses.
package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;
import static io.ontologycatalog.Model.*;

import java.util.*;

final class OntologyDerivation {
  enum Role {
    OBJECT,
    LOGICAL,
    MERGE,
    JOIN,
    EDGE,
    SKIP,
    EXISTING
  }

  record Names(String name, String inverse, String label) {}

  record FieldPlan(
      String column,
      boolean include,
      String name,
      String label,
      String target,
      boolean enabled,
      Names link,
      String confidence,
      String reason) {}

  record Details(String titleColumn, String description, Map<String, String> descriptions) {}

  record Plan(
      String table,
      Role role,
      String name,
      String label,
      String key,
      String mergeInto,
      String left,
      String right,
      boolean connect,
      Names link,
      List<FieldPlan> columns,
      String confidence,
      String reason,
      Details details) {}

  private record Match(String table, String confidence, String reason) {}

  private static final Map<String, String> IRREGULAR =
      Map.ofEntries(
          Map.entry("people", "person"),
          Map.entry("children", "child"),
          Map.entry("men", "man"),
          Map.entry("women", "woman"),
          Map.entry("feet", "foot"),
          Map.entry("teeth", "tooth"),
          Map.entry("mice", "mouse"),
          Map.entry("geese", "goose"),
          Map.entry("data", "datum"),
          Map.entry("criteria", "criterion"),
          Map.entry("analyses", "analysis"),
          Map.entry("indices", "index"),
          Map.entry("matrices", "matrix"),
          Map.entry("vertices", "vertex"),
          Map.entry("series", "series"),
          Map.entry("species", "species"),
          Map.entry("news", "news"),
          Map.entry("status", "status"),
          Map.entry("address", "address"),
          Map.entry("business", "business"),
          Map.entry("class", "class"),
          Map.entry("process", "process"),
          Map.entry("access", "access"),
          Map.entry("campus", "campus"));

  static String singular(String table) {
    String lower = table.toLowerCase(Locale.ROOT);
    int i = lower.lastIndexOf('_') + 1;
    String word = lower.substring(i);
    return lower.substring(0, i) + singularize(word);
  }

  private static String singularize(String w) {
    if (IRREGULAR.containsKey(w)) return IRREGULAR.get(w);
    int size = w.length();
    if (w.endsWith("ies") && size > 4) return w.substring(0, size - 3) + "y";
    if (w.endsWith("ves") && size > 4) return w.substring(0, size - 3) + "f";
    if (w.matches(".*(ses|xes|zes|ches|shes|sses)$")) return w.substring(0, size - 2);
    if (w.endsWith("ss") || w.endsWith("us") || w.endsWith("is")) return w;
    return w.endsWith("s") && size > 2 ? w.substring(0, size - 1) : w;
  }

  static String plain(String table) {
    return table.substring(table.indexOf('.') + 1);
  }

  private static String human(String text) {
    StringJoiner result = new StringJoiner(" ");
    for (String word : text.split("[_ .-]+"))
      if (!word.isEmpty()) result.add(Character.toUpperCase(word.charAt(0)) + word.substring(1));
    return result.toString();
  }

  private static String api(String raw, boolean upper) {
    String name = human(raw.replaceAll("[^a-zA-Z0-9]+", "_")).replace(" ", "");
    if (name.isEmpty()) name = "Field" + Integer.toUnsignedString(raw.hashCode());
    if (Character.isDigit(name.charAt(0))) name = "N" + name;
    if (!upper) name = Character.toLowerCase(name.charAt(0)) + name.substring(1);
    if (Set.of("constructor", "prototype").contains(name)) name += "Value";
    return name.substring(0, Math.min(63, name.length()));
  }

  private static String unique(String name, Set<String> used) {
    String next = name;
    for (int i = 2; !used.add(next.toLowerCase(Locale.ROOT)); i++) {
      String suffix = String.valueOf(i);
      next = name.substring(0, Math.min(63 - suffix.length(), name.length())) + suffix;
    }
    return next;
  }

  private static Names names(String base, String label, Set<String> used) {
    return new Names(
        unique(api(base, false), used), unique(api("reverse_" + base, false), used), label);
  }

  private static String key(Table t, Model original) {
    for (var o : original.objects())
      for (var s : o.sources()) if (s.table().equals(t.table())) return s.column();
    for (var i : t.indexes())
      if (i.primaryKey() && i.columns().size() == 1 && t.field(i.columns().getFirst()).key())
        return i.columns().getFirst();
    var keys = t.keys();
    if (keys.size() == 1) return keys.getFirst().column();
    for (var k : keys)
      if (k.column().equals("id") || k.column().equals(singular(plain(t.table())) + "_id"))
        return k.column();
    return "";
  }

  private static boolean subsequence(String shortName, String noun) {
    int pos = 0;
    for (char c : shortName.toCharArray()) {
      pos = noun.indexOf(c, pos);
      if (pos < 0) return false;
      pos++;
    }
    return true;
  }

  private static Match match(
      Table origin, Column c, Map<String, Table> scope, Map<String, String> keys) {
    var constraints =
        origin.foreignKeys().stream().filter(f -> f.columns().contains(c.column())).toList();
    if (!constraints.isEmpty()) {
      if (constraints.size() == 1) {
        var fk = constraints.getFirst();
        if (fk.columns().size() == 1
            && fk.targetColumns().getFirst().equals(keys.get(fk.target()))
            && scope.get(fk.target()).field(keys.get(fk.target())).type().equals(c.type()))
          return new Match(
              fk.target(),
              "HIGH",
              "数据库外键 " + fk.name() + " → " + fk.target() + "." + fk.targetColumns().getFirst());
      }
      return new Match(null, "LOW", "复合外键、多目标、目标未选或目标键不匹配");
    }
    String name = c.column().toLowerCase(Locale.ROOT);
    if (!name.endsWith("_id") || name.length() <= 3) return new Match(null, "LOW", "");
    String entity = singular(name.substring(0, name.length() - 3));
    List<String> exact = new ArrayList<>(), shortened = new ArrayList<>();
    for (Table t : scope.values()) {
      String path = t.table(), k = keys.get(path);
      if (origin == t || k.isEmpty() || !t.field(k).type().equals(c.type())) continue;
      String noun = singular(plain(path));
      if (noun.equals(entity) || plain(path).equalsIgnoreCase(entity)) exact.add(path);
      else if (entity.length() >= 3
          && noun.startsWith(entity.substring(0, 2))
          && noun.endsWith(entity.substring(entity.length() - 1))
          && subsequence(entity, noun)) shortened.add(path);
    }
    var candidates = exact.isEmpty() ? shortened : exact;
    if (candidates.size() == 1)
      return new Match(
          candidates.getFirst(),
          exact.isEmpty() ? "LOW" : "MEDIUM",
          exact.isEmpty() ? "名称缩写与键类型匹配，需确认" : "字段名与表名单数及键类型匹配");
    return new Match(null, "LOW", candidates.isEmpty() ? "没有唯一的同类型目标" : "存在多个同名目标，请指定");
  }

  static List<Plan> analyze(List<Table> selected, Model original) {
    return analyze(selected, original, selected);
  }

  static List<Plan> analyze(List<Table> selected, Model original, List<Table> available) {
    Map<String, Table> scope = new LinkedHashMap<>();
    Map<String, String> keys = new HashMap<>();
    Map<String, ObjectType> existing = new HashMap<>();
    Set<String> apiNames = new HashSet<>(),
        directions = new HashSet<>(),
        labels = new HashSet<>(),
        joins = new HashSet<>();
    for (var o : original.objects()) {
      apiNames.add(o.name().toLowerCase(Locale.ROOT));
      labels.add(o.label().toLowerCase(Locale.ROOT));
      for (var s : o.sources()) existing.put(s.table(), o);
    }
    for (var l : original.links()) {
      directions.add(l.name().toLowerCase(Locale.ROOT));
      directions.add(l.inverse().toLowerCase(Locale.ROOT));
      if ("JOIN_TABLE".equals(l.method())) joins.add(l.table());
    }
    // Already mapped sources are valid link targets, but only selected tables can add fields.
    for (Table t : available) {
      if (existing.containsKey(t.table())) scope.put(t.table(), t);
    }
    for (Table t : selected) scope.put(t.table(), t);
    for (Table t : scope.values()) {
      keys.put(t.table(), key(t, original));
    }
    var result = new ArrayList<Plan>();
    for (Table t : selected) {
      String path = t.table(), key = keys.get(path), noun = singular(plain(path));
      var old = existing.get(path);
      boolean collision =
          selected.stream().filter(x -> singular(plain(x.table())).equals(noun)).count() > 1;
      String stem = collision ? path.substring(0, path.indexOf('.')) + "_" + noun : noun;
      String name = old != null ? old.name() : unique(api(stem, true), apiNames);
      String label =
          old != null
              ? old.label()
              : unique(human(noun) + (collision ? " (" + path.split("[.]")[0] + ")" : ""), labels);
      Set<String> attributes = new HashSet<>(), propertyLabels = new HashSet<>();
      if (old != null)
        for (var p : old.properties()) {
          attributes.add(p.name().toLowerCase(Locale.ROOT));
          propertyLabels.add(p.label().toLowerCase(Locale.ROOT));
        }
      List<FieldPlan> fields = new ArrayList<>(), refs = new ArrayList<>();
      for (var c : t.columns()) {
        String field = c.column();
        var prop =
            old == null
                ? null
                : old.properties().stream()
                    .filter(p -> path.equals(p.table()) && field.equals(p.column()))
                    .findFirst()
                    .orElse(null);
        String display = prop != null ? prop.label() : unique(human(field), propertyLabels);
        String attribute = prop != null ? prop.name() : unique(api(field, false), attributes);
        Match m = match(t, c, scope, keys);
        String relation = field.replaceFirst("(?i)_id$", "");
        FieldPlan fp =
            new FieldPlan(
                field,
                c.logical() != null,
                attribute,
                display,
                m.table,
                "HIGH".equals(m.confidence) && prop == null,
                names(name + "_" + relation, human(relation), directions),
                m.confidence,
                m.reason);
        fields.add(fp);
        if (m.table != null && !field.equals(key)) refs.add(fp);
      }
      String left = refs.isEmpty() ? "" : refs.getFirst().column(),
          right = refs.size() < 2 ? "" : refs.get(1).column();
      boolean pair = refs.size() == 2, strong = pair && refs.stream().allMatch(FieldPlan::enabled);
      Role role = Role.OBJECT;
      String confidence = "HIGH", reason = "非空单列唯一键";
      if (old != null) {
        role = Role.EXISTING;
        reason = "保留已有对象与映射，只追加新项";
        if (!pair || original.links().stream().anyMatch(l -> old.name().equals(l.backing()))) {
          left = right = "";
        }
        strong = false;
      } else if (joins.contains(path)) {
        role = Role.SKIP;
        reason = "已作为中间表映射";
      } else if (pair && t.columns().size() == 2) {
        role = Role.JOIN;
        confidence = strong ? "HIGH" : "MEDIUM";
        reason = "两列指向对象，候选中间表";
      } else if (key.isEmpty()) {
        role = Role.SKIP;
        confidence = "LOW";
        reason = t.keys().isEmpty() ? "无可用单列唯一键，可指定为中间表" : "存在多个可用键，请手动选择";
      } else if (pair) {
        role = Role.EDGE;
        confidence = strong ? "HIGH" : "MEDIUM";
        reason = "独立键和两个关联端点，候选关系对象";
      }
      String hint = "";
      if (role == Role.OBJECT && key.endsWith("_id") && !key.equals(noun + "_id")) {
        var matches =
            scope.values().stream()
                .filter(
                    other ->
                        other != t
                            && !keys.get(other.table()).isEmpty()
                            && keys.get(other.table())
                                .equals(singular(plain(other.table())) + "_id")
                            && other
                                .field(keys.get(other.table()))
                                .type()
                                .equals(t.field(key).type()))
                .toList();
        if (matches.size() == 1) {
          hint = matches.getFirst().table();
          confidence = "LOW";
          reason = "键类型相同，可考虑合并到 " + hint + "，需确认业务含义";
        }
      }
      result.add(
          new Plan(
              path,
              role,
              name,
              label,
              key,
              hint,
              left,
              right,
              strong,
              names(name + "_association", label + " association", directions),
              fields,
              confidence,
              reason,
              null));
    }
    return result;
  }
}

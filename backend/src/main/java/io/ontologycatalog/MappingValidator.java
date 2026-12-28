package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.util.*;
import org.springframework.stereotype.Component;

@Component
class MappingValidator {
  private final FieldCatalog pg;

  MappingValidator(FieldCatalog pg) {
    this.pg = pg;
  }

  // Inspect the current catalog before publishing and reading, including dropped keys.
  void check(Model model) {
    KnowledgeRules.domain(model);
    require(model.description() == null || model.description().length() <= 4096, "领域描述过长");
    require(model.objects() != null && model.links() != null, "请提供 objects 和 links");
    Map<String, Map<String, Postgres.Field>> fields = new HashMap<>();
    if (model.objects().stream().anyMatch(o -> o != null && !o.sources().isEmpty()))
      for (var field : pg.fields(Postgres.codes(model.objects(), model.links()))) {
        fields.computeIfAbsent(field.table(), t -> new HashMap<>()).put(field.column(), field);
      }
    Map<String, String> keys = new HashMap<>();
    Set<String> labels = new HashSet<>();
    for (ObjectType o : model.objects()) {
      require(o != null, "空对象定义");
      KnowledgeRules.checkNotes("CLASS", o.notes());
      api(o.name());
      api(o.key());
      label(o.label());
      require(!keys.containsKey(o.name()) && labels.add(o.label()), "对象重名 " + o.name());
      require(
          o.sources() != null && o.sources().size() <= 70 && o.properties() != null,
          "单个对象最多绑定 70 张表");
      keys.put(o.name(), null);
      Set<String> tables = new HashSet<>();
      for (Source s : o.sources()) {
        require(s != null && tables.add(s.table()), "重复或空数据源");
        var key = field(fields, s.table(), s.column());
        require(key.key(), "主键须为非空、单列唯一键 " + s.table() + "." + s.column());
        require(keyType(key.type()), "不支持此主键类型");
        String previous = keys.putIfAbsent(o.name(), key.type());
        require(previous == null || previous.equals(key.type()), "多表主键 PostgreSQL 类型不一致");
      }
      Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
      names.add(o.key());
      Set<String> propertyLabels = new HashSet<>(Set.of(o.key()));
      for (Property p : o.properties()) {
        require(p != null, "空属性定义");
        KnowledgeRules.checkNotes("PROPERTY", p.notes());
        api(p.name());
        label(p.label());
        require(names.add(p.name()) && propertyLabels.add(p.label()), "属性重复或来源冲突 " + p.name());
        require(
            p.type() != null
                && Set.of("STRING", "INT", "DECIMAL", "FLOAT", "BOOLEAN", "DATE", "DATETIME", "URI")
                    .contains(p.type()),
            "属性类型无效");
        if (blank(p.table()) && blank(p.column())) continue;
        require(tables.contains(p.table()), "属性来源必须先映射到所属对象 " + p.name());
        var column = field(fields, p.table(), p.column());
        require(
            p.type() != null && p.type().equals(logicalType(column.type())),
            p.name() + " 的类型应为 " + logicalType(column.type()));
      }
      require(
          o.key().equals(o.title())
              || o.properties().stream().anyMatch(p -> p.name().equals(o.title())),
          "标题属性不存在 " + o.name());
    }
    Set<String> directions = new HashSet<>();
    Set<List<String>> linkLabels = new HashSet<>();
    for (Link l : model.links()) {
      require(l != null, "空关系定义");
      KnowledgeRules.checkNotes("RELATIONSHIP", l.notes());
      api(l.name());
      api(l.inverse());
      label(l.label());
      require(directions.add(l.name()) && directions.add(l.inverse()), "关系 API 名重复");
      model.endpoint(l.from());
      model.endpoint(l.to());
      require(linkLabels.add(List.of(l.from(), l.to(), l.label())), "相同起止对象之间的关系名称重复");
      if ("LOGICAL".equals(l.method())) {
        require(
            l.cardinality() == null
                || Set.of("ONE_TO_ONE", "MANY_TO_ONE", "ONE_TO_MANY", "MANY_TO_MANY")
                    .contains(l.cardinality()),
            "关系基数错误");
        continue;
      }
      ObjectType from = model.object(l.from());
      require(keys.get(l.from()) != null && keys.get(l.to()) != null, "物理关系需要映射两端的业务表");
      require(l.cardinality() != null, "关系缺少基数");
      switch (l.method()) {
        case "FOREIGN_KEY" -> {
          require(Set.of("MANY_TO_ONE", "ONE_TO_ONE").contains(l.cardinality()), "外键应从引用端指向主键端");
          Property p = from.property(l.foreignProperty());
          var fk = field(fields, p.table(), p.column());
          require(fk.type().equals(keys.get(l.to())), "外键类型和目标主键不一致 " + l.name());
          require(!l.cardinality().equals("ONE_TO_ONE") || fk.key(), "一对一要求非空唯一外键");
        }
        case "JOIN_TABLE" -> {
          require(l.cardinality().equals("MANY_TO_MANY"), "关联表使用 MANY_TO_MANY");
          require(
              field(fields, l.table(), l.sourceColumn()).type().equals(keys.get(l.from()))
                  && field(fields, l.table(), l.targetColumn()).type().equals(keys.get(l.to()))
                  && !l.sourceColumn().equals(l.targetColumn()),
              "关联表列不匹配");
        }
        case "OBJECT_BACKED" -> {
          require(l.cardinality().equals("MANY_TO_MANY"), "关系对象使用 MANY_TO_MANY");
          model.object(l.backing());
          require(!Objects.equals(l.sourceLink(), l.targetLink()), "需要两个不同的外键关系");
          endpoint(model.link(l.sourceLink()), l.backing(), l.from());
          endpoint(model.link(l.targetLink()), l.backing(), l.to());
        }
        default -> throw invalid("未知关系映射方式");
      }
    }
  }

  private static void endpoint(Link fk, String backing, String end) {
    require(
        "FOREIGN_KEY".equals(fk.method()) && backing.equals(fk.from()) && end.equals(fk.to()),
        "关系对象必须通过外键指向对应端点");
  }

  private static Postgres.Field field(
      Map<String, Map<String, Postgres.Field>> fields, String table, String name) {
    var columns = fields.get(table);
    require(columns != null && columns.containsKey(name), "找不到可读字段 " + table + "." + name);
    return columns.get(name);
  }

  static boolean keyType(String type) {
    return Set.of("int2", "int4", "int8", "uuid", "text", "varchar").contains(type);
  }

  static String logicalType(String pg) {
    return switch (pg) {
      case "uuid", "text", "varchar", "bpchar" -> "STRING";
      case "int2", "int4", "int8" -> "INT";
      case "numeric" -> "DECIMAL";
      case "float4", "float8" -> "FLOAT";
      case "bool" -> "BOOLEAN";
      case "date" -> "DATE";
      case "timestamp", "timestamptz" -> "DATETIME";
      default -> throw invalid("暂不支持字段类型 " + pg);
    };
  }

  static void domain(String name) {
    require(name != null && name.matches("[a-z][a-z0-9_-]{0,62}"), "领域标识须为小写英文开头，限 63 位");
  }

  static void api(String name) {
    require(
        name != null
            && name.matches("[A-Za-z][A-Za-z0-9_]{0,62}")
            && !Set.of("constructor", "prototype").contains(name),
        "无效 API 名 " + name);
  }

  static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  static void label(String value) {
    require(
        value != null
            && !value.isBlank()
            && value.length() <= 200
            && value.chars().noneMatch(Character::isISOControl),
        "显示名称为空、过长或含控制字符");
  }
}

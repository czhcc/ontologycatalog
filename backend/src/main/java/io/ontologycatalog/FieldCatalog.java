package io.ontologycatalog;

import java.util.List;

@FunctionalInterface
interface FieldCatalog {
  List<Postgres.Field> fields();

  default List<Postgres.Field> fields(java.util.Set<String> sources) {
    return fields();
  }
}

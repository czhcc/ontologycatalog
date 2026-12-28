package io.ontologycatalog;

import java.util.List;

@FunctionalInterface
interface FieldCatalog {
  List<Postgres.Field> fields();
}

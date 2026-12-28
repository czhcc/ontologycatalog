package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class JdbcDriversTest {
  private final JdbcDrivers registry = new JdbcDrivers();

  @Test
  void dropdownReflectsRuntimeDriversAndTemplates() {
    assertTrue(registry.types().size() >= 6);
    for (var t : registry.types()) {
      assertEquals(t, registry.resolve(t.databaseType(), t.driverClassName(), t.template(), false));
      if (!t.installed())
        assertThrows(
            IllegalArgumentException.class,
            () -> registry.resolve(t.databaseType(), null, t.template(), true));
    }
    assertEquals(
        "org.postgresql.Driver",
        registry
            .resolve(
                "POSTGRESQL",
                null,
                "jdbc:postgresql://[::1]:5432/business?sslmode=require&ApplicationName=catalog",
                true)
            .driverClassName());
    assertEquals(
        "org.h2.Driver",
        registry
            .resolve("H2", null, "jdbc:h2:tcp://localhost:9092/business", true)
            .driverClassName());
  }

  @Test
  void rejectsArbitraryClassesAndSensitiveOrExecutableOptions() {
    for (String url :
        List.of(
            "jdbc:h2:file:./data/ontologycatalog",
            "jdbc:h2:mem:test",
            "jdbc:h2:tcp://localhost/business;INIT=x",
            "jdbc:h2:tcp://localhost/business;PASSWORD=hidden"))
      assertThrows(IllegalArgumentException.class, () -> registry.resolve("H2", null, url, false));
    for (String url :
        List.of(
            "jdbc:postgresql://a:65536/b",
            "jdbc:postgresql://u:p@db/a",
            "jdbc:postgresql://a/b?password=hidden",
            "jdbc:postgresql://a/b?options=x",
            "jdbc:mysql://a/b"))
      assertThrows(
          IllegalArgumentException.class, () -> registry.resolve("POSTGRESQL", null, url, false));
    assertThrows(
        IllegalArgumentException.class,
        () -> registry.resolve("POSTGRESQL", "java.lang.String", "jdbc:postgresql://a/b", false));
    assertThrows(
        IllegalArgumentException.class,
        () -> registry.resolve("OTHER", null, "jdbc:h2:tcp://localhost/db", false));
  }

  @Test
  void additionalTypesUseServerConfiguration() {
    registry.setExtra(
        Map.of(
            "warehouse",
            new JdbcDrivers.Extra(
                "Warehouse",
                "example.Driver",
                "jdbc:warehouse://host/db",
                "jdbc:warehouse://[a-z]+/[a-z]+")));
    var t = registry.resolve("WAREHOUSE", null, "jdbc:warehouse://host/db", false);
    assertFalse(t.installed());
    assertEquals("example.Driver", t.driverClassName());
  }
}

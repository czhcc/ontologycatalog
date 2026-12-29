package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class JdbcDriversTest {
  private final JdbcDrivers registry = new JdbcDrivers();

  @Test
  void bundledDriversAcceptTheirRegisteredTemplates() throws SQLException {
    assertEquals(
        Set.of("POSTGRESQL", "H2", "MYSQL", "MARIADB", "SQLSERVER", "ORACLE"),
        registry.types().stream().map(JdbcDrivers.Type::databaseType).collect(Collectors.toSet()));
    for (var t : registry.types()) {
      assertTrue(t.installed(), t.databaseType());
      assertEquals(t, registry.resolve(t.databaseType(), t.driverClassName(), t.template(), true));
      var driver = DriverManager.getDriver(t.template());
      assertEquals(t.driverClassName(), driver.getClass().getName(), t.databaseType());
      assertTrue(driver.acceptsURL(t.template()), t.databaseType());
    }
  }

  @Test
  void acceptsSupportedConnectionOptions() {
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
    assertThrows(
        IllegalArgumentException.class,
        () -> registry.resolve("WAREHOUSE", null, t.template(), true));
    assertEquals("example.Driver", t.driverClassName());
  }
}

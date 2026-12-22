package com.hotelmanagement.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Put this on every test class that connects to PostgreSQL. Before JUnit creates the test instance
 * (and therefore before Spring starts or Flyway can migrate), {@link TestDatabaseGuard} verifies that
 * the database URL is exactly the {@value TestDatabaseGuard#REQUIRED_DATABASE} database and fails the
 * class otherwise.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@ExtendWith(TestDatabaseGuard.class)
public @interface RequireTestDatabase {
}

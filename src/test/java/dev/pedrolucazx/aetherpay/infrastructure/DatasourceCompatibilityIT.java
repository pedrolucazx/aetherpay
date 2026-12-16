package dev.pedrolucazx.aetherpay.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Prova MyBatis 4.1.0 + Flyway + MySQL 8 reais no Boot 4.2 (SC-007). Roda no failsafe (`verify`). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "spring.autoconfigure.exclude=")
class DatasourceCompatibilityIT {

	@Container
	@ServiceConnection
	static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.0");

	@Autowired DataSource dataSource;
	@Autowired SqlSessionFactory sqlSessionFactory;
	@Autowired Flyway flyway;

	@Test
	void contextStartsWithMyBatisAndFlywayAgainstRealMySql() throws Exception {
		assertThat(sqlSessionFactory).isNotNull();
		assertThat(flyway.info().applied()).isEmpty(); // db/migration ainda sem V*
		try (var c = dataSource.getConnection()) {
			assertThat(c.getMetaData().getDatabaseProductName()).isEqualTo("MySQL");
			assertThat(c.getMetaData().getDatabaseMajorVersion()).isEqualTo(8);
		}
	}
}

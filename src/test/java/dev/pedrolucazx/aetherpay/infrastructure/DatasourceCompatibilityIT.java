package dev.pedrolucazx.aetherpay.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Prova MyBatis 4.1.0 + Flyway + MySQL 8 reais no Boot 4.2 (SC-007). Roda no failsafe (`verify`) e,
 * sem `disabledWithoutDocker`, falha (nao pula) quando o Docker nao existe.
 */
@Testcontainers
@SpringBootTest(properties = "spring.flyway.locations=classpath:db/it-migration")
class DatasourceCompatibilityIT {

	@Container
	@ServiceConnection
	static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.0")
			.withCommand("--innodb-lock-wait-timeout=3");

	@Autowired DataSource dataSource;
	@Autowired Flyway flyway;
	@Autowired ProbeMapper probeMapper;

	@Test
	void flywayAppliesMigrationAndMyBatisReadsItBackFromRealMySql() throws Exception {
		MigrationInfo[] applied = flyway.info().applied();
		assertThat(applied).hasSize(1);
		assertThat(applied[0].getState()).isEqualTo(MigrationState.SUCCESS);
		assertThat(probeMapper.labelById(1L)).isEqualTo("aetherpay");
		try (var c = dataSource.getConnection(); var rs = c.createStatement().executeQuery("SELECT @@innodb_lock_wait_timeout")) {
			assertThat(c.getMetaData().getDatabaseProductName()).isEqualTo("MySQL");
			assertThat(c.getMetaData().getDatabaseMajorVersion()).isEqualTo(8);
			assertThat(rs.next()).isTrue();
			assertThat(rs.getInt(1)).isEqualTo(3); // regra 5: innodb_lock_wait_timeout = 3
		}
	}
}

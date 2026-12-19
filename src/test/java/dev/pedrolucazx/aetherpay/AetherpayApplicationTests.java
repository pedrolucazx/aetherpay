package dev.pedrolucazx.aetherpay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

@SpringBootTest
class AetherpayApplicationTests {
	@Autowired Environment environment;

	@MockitoBean AccountMapper accountMapper;
	@MockitoBean BalanceMapper balanceMapper;
	@MockitoBean LedgerMapper ledgerMapper;

	@Test
	void contextLoads() {
	}

	@Test
	void mainConfigIsLoadedAlongsideTestProfile() {
		assertThat(environment.getActiveProfiles()).contains("test");
		assertThat(environment.getProperty("spring.flyway.locations")).isEqualTo("classpath:db/migration");
		assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("true");
	}

	@Test
	void mainConfigHasNoPasswordDefaultAndImportsOptionalDotEnv() throws IOException {
		var main = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
		assertThat(main.getProperty("spring.datasource.password")).isEqualTo("${MYSQL_PASSWORD}");
		assertThat(main.getProperty("spring.config.import")).isEqualTo("optional:file:.env[.properties]");
	}
}

package dev.pedrolucazx.aetherpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;
import dev.pedrolucazx.aetherpay.infrastructure.repository.OutboxMapper;
import dev.pedrolucazx.aetherpay.payment.repository.TransactionMapper;

@SpringBootTest
@AutoConfigureMockMvc
class AetherpayApplicationTests {
	@Autowired Environment environment;
	@Autowired MockMvc mockMvc;

	@MockitoBean AccountMapper accountMapper;
	@MockitoBean BalanceMapper balanceMapper;
	@MockitoBean LedgerMapper ledgerMapper;
	@MockitoBean OutboxMapper outboxMapper;
	@MockitoBean TransactionMapper transactionMapper;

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

	@Test
	void swaggerUiIsServedUnderDocs() throws Exception {
		mockMvc.perform(get("/docs"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/swagger-ui/index.html"));
	}
}

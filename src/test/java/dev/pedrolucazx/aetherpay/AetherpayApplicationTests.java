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
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AetherpayApplicationTests {

	@Autowired Environment environment;
	@Autowired MockMvc mockMvc;

	@Test
	void contextLoads() {
	}

	/** TA-5: o perfil de teste soma ao application.properties principal, nao o sombreia. */
	@Test
	void mainConfigIsLoadedAlongsideTestProfile() {
		assertThat(environment.getActiveProfiles()).contains("test");
		assertThat(environment.getProperty("spring.flyway.locations")).isEqualTo("classpath:db/migration");
		assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("true");
	}

	/** SF-4/SF-5: sem senha default no codigo; .env local e opcional e carregado pelo Boot. */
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

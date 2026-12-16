package dev.pedrolucazx.aetherpay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

@SpringBootTest
class AetherpayApplicationTests {

	@Autowired Environment environment;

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
}

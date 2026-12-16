package dev.pedrolucazx.aetherpay.infrastructure.web;

import dev.pedrolucazx.aetherpay.infrastructure.service.HealthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(HealthController.class)
@Import(HealthService.class)
class HealthControllerWebTest {

	@Autowired
	MockMvc mockMvc;

	@Test
	void getHealthRetorna200ComJson() throws Exception {
		mockMvc.perform(get("/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.service").value("aetherpay"))
				.andExpect(jsonPath("$.status").value("UP"));
	}
}

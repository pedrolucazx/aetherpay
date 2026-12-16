package dev.pedrolucazx.aetherpay.infrastructure.web;

import dev.pedrolucazx.aetherpay.infrastructure.service.HealthService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HealthControllerTest {

	@Test
	void healthRetornaServicoEStatus() {
		HealthController controller = new HealthController(new HealthService());

		HealthResponse resposta = controller.health();

		assertEquals("aetherpay", resposta.service());
		assertEquals("UP", resposta.status());
	}
}

package dev.pedrolucazx.payments.infrastructure.web;

import dev.pedrolucazx.payments.application.HealthService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HealthControllerTest {

	@Test
	void healthRetornaServicoEStatus() {
		HealthController controller = new HealthController(new HealthService());

		HealthResponse resposta = controller.health();

		assertEquals("payment-core", resposta.service());
		assertEquals("UP", resposta.status());
	}
}

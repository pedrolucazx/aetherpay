package dev.pedrolucazx.aetherpay.infrastructure.web;

import dev.pedrolucazx.aetherpay.infrastructure.service.HealthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Saúde", description = "Verificação de disponibilidade da API")
public class HealthController {
	private final HealthService healthService;
	public HealthController(HealthService healthService) {
		this.healthService = healthService;
	}
	
	@GetMapping("/health")
	@Operation(summary = "Verifica o status do serviço")
	public HealthResponse health() {
		return new HealthResponse("aetherpay", healthService.health());
	}
}

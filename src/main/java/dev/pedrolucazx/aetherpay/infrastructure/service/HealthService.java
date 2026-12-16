package dev.pedrolucazx.aetherpay.infrastructure.service;

import org.springframework.stereotype.Service;

@Service
public class HealthService {
	public String health() {
		 return "UP";
	}
}

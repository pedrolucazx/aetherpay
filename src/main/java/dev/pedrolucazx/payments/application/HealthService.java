package dev.pedrolucazx.payments.application;

import org.springframework.stereotype.Service;

@Service
public class HealthService {
	public String health() {
		 return "UP";
	}
}

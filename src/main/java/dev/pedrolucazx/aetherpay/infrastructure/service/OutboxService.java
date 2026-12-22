package dev.pedrolucazx.aetherpay.infrastructure.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.pedrolucazx.aetherpay.infrastructure.repository.OutboxMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OutboxService {
	private final OutboxMapper outboxMapper;
	private final JsonMapper jsonMapper;

	public OutboxService(OutboxMapper outboxMapper, JsonMapper jsonMapper) {
		this.outboxMapper = outboxMapper;
		this.jsonMapper = jsonMapper;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void append(String eventId, String aggregateType, String aggregateId, String eventType, Object payload) {
		if (payload == null) {
			throw new IllegalStateException("Payload do outbox não pode ser nulo.");
		}
		String json;
		try {
			json = jsonMapper.writeValueAsString(payload);
		} catch (JacksonException ex) {
			throw new IllegalStateException("Falha ao serializar evento do outbox " + eventId, ex);
		}
		int rows = outboxMapper.insert(eventId, aggregateType, aggregateId, eventType, json);
		if (rows != 1) {
			throw new IllegalStateException("Inserção no outbox afetou " + rows + " linhas.");
		}
	}
}

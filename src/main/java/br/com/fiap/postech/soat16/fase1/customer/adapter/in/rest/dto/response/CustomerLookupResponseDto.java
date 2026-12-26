package br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.dto.response;

import java.util.UUID;

public record CustomerLookupResponseDto(UUID customerId, boolean active) { }

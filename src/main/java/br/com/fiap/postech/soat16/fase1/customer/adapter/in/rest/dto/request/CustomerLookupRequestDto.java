package br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.dto.request;

import jakarta.validation.constraints.NotBlank;

public record CustomerLookupRequestDto(
        @NotBlank(message = "document cannot be blank")
        String document
) { }

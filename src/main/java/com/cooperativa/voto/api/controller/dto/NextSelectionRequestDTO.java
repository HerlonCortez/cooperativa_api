package com.cooperativa.voto.api.controller.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record NextSelectionRequestDTO(
        @NotNull(message = "O ID da pauta é obrigatório")
        Long agendaId,

        @JsonProperty("cpf")
        @NotBlank(message = "O CPF do associado é obrigatório")
        String cpf

) {
    public String getCpf() {
        return cpf;
    }
}

package com.cooperativa.voto.api.controller.dto;

import com.cooperativa.voto.api.infrastructure.enums.OptionVoteEnum;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record RecordVoteRequestDTO(
        @JsonProperty("agendaId")
        @NotNull(message = "O ID da pauta é obrigatório")
        Long agendaId,

        @JsonProperty("cpf")
        @NotBlank(message = "O CPF do associado é obrigatório")
        String cpf,

        @JsonProperty("vote")
        @NotNull(message = "A opção de voto é obrigatória")
        OptionVoteEnum vote
) {
    public String getCpf() {
        return cpf;
    }
}

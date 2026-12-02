package com.prog2.appointment.user.infrastructure.web.mapper;

import org.springframework.stereotype.Component;
import com.prog2.appointment.user.domain.model.RegistrationData;
import com.prog2.appointment.user.infrastructure.web.dto.RegistrationRequest;
import com.prog2.appointment.user.domain.model.UserToken;
import com.prog2.appointment.user.infrastructure.web.dto.AuthenticationResponse;

/** Traduce registro y login. Del registro solo copia los campos de perfil admitidos por el contrato público. */
@Component
public final class UserDtoMapper {
    public RegistrationData toDomain(RegistrationRequest request) {
        return new RegistrationData(request.login(), request.firstName(), request.lastName(),
                request.email(), request.imageUrl(), request.langKey());
    }

    public AuthenticationResponse toResponse(UserToken token) {
        return new AuthenticationResponse(token.value());
    }
}

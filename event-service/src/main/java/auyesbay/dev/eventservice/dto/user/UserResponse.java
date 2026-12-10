package auyesbay.dev.eventservice.dto.user;

import auyesbay.dev.eventservice.domain.Role;

import java.time.Instant;
import java.util.Set;

public record UserResponse(
        Long id,
        String email,
        String fullName,
        Set<Role> roles,
        Instant createdAt
) {
}

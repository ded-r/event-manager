package auyesbay.dev.eventservice.dto.user;

public record AuthResponse(
        String tokenType,
        String accessToken,
        String refreshToken,
        Long expiresInSeconds
) {
    public AuthResponse(String accessToken, String refreshToken, Long expiresInSeconds) {
        this("Bearer", accessToken, refreshToken, expiresInSeconds);
    }
}

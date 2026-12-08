package com.scheduleappointments.user;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17:///users",
        "spring.kafka.admin.auto-create=false",
        "outbox.relay.enabled=false"
})
class AuthTest {

    @Autowired
    UserController users;

    @Autowired
    AuthController auth;

    @Autowired
    JwtDecoder jwtDecoder;

    @Autowired
    JsonMapper json;

    @Test
    void loginReturnsATokenThatIdentifiesTheUser() {
        User ana = users.register(new UserController.RegisterRequest("Ana", "Ana@Example.com", User.Role.CLIENT, "s3cret-pass"));

        // email is case-insensitive, as at registration
        String token = auth.login(new AuthController.LoginRequest("ana@example.com", "s3cret-pass")).accessToken();

        Jwt jwt = jwtDecoder.decode(token);
        assertEquals(ana.getId().toString(), jwt.getSubject());
        assertEquals("CLIENT", jwt.getClaimAsString("role"));
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSame401() {
        users.register(new UserController.RegisterRequest("Bob", "bob@example.com", User.Role.PROFESSIONAL, "right-password"));

        var wrongPassword = assertThrows(ResponseStatusException.class,
                () -> auth.login(new AuthController.LoginRequest("bob@example.com", "wrong-password")));
        var unknownEmail = assertThrows(ResponseStatusException.class,
                () -> auth.login(new AuthController.LoginRequest("nobody@example.com", "right-password")));

        assertEquals(HttpStatus.UNAUTHORIZED, wrongPassword.getStatusCode());
        assertEquals(wrongPassword.getReason(), unknownEmail.getReason());
    }

    @Test
    void passwordHashIsNeverSerialized() {
        User carl = users.register(new UserController.RegisterRequest("Carl", "carl@example.com", User.Role.CLIENT, "another-pass"));

        String body = json.writeValueAsString(carl);
        assertFalse(body.contains("password"), body);
        assertFalse(body.contains(carl.getPasswordHash()), body);
    }
}

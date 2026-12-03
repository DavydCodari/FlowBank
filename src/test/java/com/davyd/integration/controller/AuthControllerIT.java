package com.davyd.integration.controller;

import com.davyd.auth.AuthService;
import com.davyd.auth.AuthController;
import com.davyd.auth.UserCredentialsRepository;
import com.davyd.common.exception.GlobalExceptionHandler;
import com.davyd.auth.dto.request.LoginRequest;
import com.davyd.auth.dto.request.RegisterRequest;
import com.davyd.integration.TestcontainersConfiguration;
import com.davyd.user.UserRepository;
import com.davyd.user.dto.response.UserResponse;
import com.davyd.security.principal.FlowBankPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthControllerIT {
    private static final String EMAIL = "tester@example.com";
    private static final String PASSWORD = "long-enough-password";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuthService authService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserCredentialsRepository credentialsRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @AfterEach
    void cleanUp() {
        credentialsRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void shouldExposeCsrfTokenWithoutAuthentication() throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());

        assertFalse(csrf.token().isBlank());
        assertFalse(csrf.headerName().isBlank());
        assertFalse(csrf.parameterName().isBlank());
        mockMvc.perform(get("/auth/me").session(csrf.session()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldPublishCurrentOpenApiResponseDescriptions() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                        .with(user(new FlowBankPrincipal(1L, EMAIL, "unused"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/auth/login'].post.responses['429'].description")
                        .value(org.hamcrest.Matchers.containsString("Retry-After")))
                .andExpect(jsonPath("$.paths['/auth/register'].post.responses['500'].description")
                        .value(org.hamcrest.Matchers.containsString("If the account was created")))
                .andExpect(jsonPath("$.paths['/accounts/{id}'].get.responses['404'].description")
                        .value(org.hamcrest.Matchers.containsString("not owned")))
                .andExpect(jsonPath("$.paths['/transactions/by-account/{accountId}'].get.description")
                        .value(org.hamcrest.Matchers.containsString("pageable sort parameter is ignored")))
                .andExpect(jsonPath("$.paths['/analytics/accounts/{id}'].get.responses['404'].description")
                        .value(org.hamcrest.Matchers.containsString("not owned")));
    }

    @Test
    void shouldRegisterHashPasswordAndAuthenticateSession() throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());
        String oldSessionId = csrf.session().getId();

        MvcResult result = mockMvc.perform(post("/auth/register")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Tester"))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        long userId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
        assertEquals(1, userRepository.count());
        assertEquals(1, credentialsRepository.count());
        String hash = credentialsRepository.findById(userId).orElseThrow().getPasswordHash();
        assertNotEquals(PASSWORD, hash);
        assertTrue(passwordEncoder.matches(PASSWORD, hash));
        assertNotEquals(oldSessionId, csrf.session().getId());
        assertCurrentUser(csrf.session(), userId);
        assertOldCsrfRejectedAndFreshTokenAccepted(csrf);
    }

    @Test
    void shouldMatchEmailIgnoringCaseForRegistrationAndLogin() throws Exception {
        String originalEmail = "Tester@Example.com";
        CsrfSession registrationCsrf = getCsrf(new MockHttpSession());
        mockMvc.perform(post("/auth/register")
                        .session(registrationCsrf.session()).header(registrationCsrf.headerName(), registrationCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("Tester", originalEmail, PASSWORD))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(originalEmail));

        CsrfSession duplicateCsrf = getCsrf(new MockHttpSession());
        mockMvc.perform(post("/auth/register")
                        .session(duplicateCsrf.session()).header(duplicateCsrf.headerName(), duplicateCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("Tester", EMAIL, PASSWORD))))
                .andExpect(status().isConflict());

        MockHttpSession loginSession = login("TESTER@example.COM");
        assertCurrentUser(loginSession, userRepository.findByEmail(EMAIL).orElseThrow().getId());
        assertEquals(1, userRepository.count());
        assertEquals(1, credentialsRepository.count());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAccountAndAskUserToLoginWhenAutomaticLoginFails(boolean failSavingSession) throws Exception {
        AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
        SessionAuthenticationStrategy sessionStrategy = mock(SessionAuthenticationStrategy.class);
        SecurityContextRepository contextRepository = mock(SecurityContextRepository.class);
        if (failSavingSession) {
            when(authenticationManager.authenticate(any())).thenReturn(
                    UsernamePasswordAuthenticationToken.authenticated(EMAIL, null, java.util.List.of()));
            doThrow(new IllegalStateException("session store unavailable"))
                    .when(contextRepository).saveContext(any(), any(), any());
        } else {
            when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("failure"));
        }
        MockMvc isolatedMvc = MockMvcBuilders.standaloneSetup(new AuthController(
                        authService, authenticationManager, sessionStrategy, contextRepository,
                        mock(com.davyd.user.UserService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        MockHttpSession failedSession = new MockHttpSession();

        isolatedMvc.perform(post("/auth/register").session(failedSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(
                        "Account created, but automatic login failed. Please log in separately."));

        assertTrue(failedSession.isInvalid());
        assertEquals(1, userRepository.count());
        assertEquals(1, credentialsRepository.count());
        assertCurrentUser(login(EMAIL), userRepository.findByEmail(EMAIL).orElseThrow().getId());
    }

    @Test
    void shouldReturn409WhenEmailIsAlreadyRegistered() throws Exception {
        UserResponse existing = authService.register("Tester", EMAIL, PASSWORD);
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/register")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        assertEquals(1, userRepository.count());
        assertEquals(1, credentialsRepository.count());
        assertEquals("Tester", userRepository.findById(existing.id()).orElseThrow().getName());
        mockMvc.perform(get("/auth/me").session(csrf.session()))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @MethodSource("invalidRegistrations")
    void shouldReturn400ForInvalidRegistration(RegisterRequest request) throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/register")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        assertEquals(0, userRepository.count());
        assertEquals(0, credentialsRepository.count());
    }

    static Stream<RegisterRequest> invalidRegistrations() {
        return Stream.of(
                new RegisterRequest("", EMAIL, PASSWORD),
                new RegisterRequest("ab", EMAIL, PASSWORD),
                new RegisterRequest("a".repeat(51), EMAIL, PASSWORD),
                new RegisterRequest("Tester", "", PASSWORD),
                new RegisterRequest("Tester", "invalid-email", PASSWORD),
                new RegisterRequest("Tester", "a".repeat(40) + "@example.com", PASSWORD),
                new RegisterRequest("Tester", EMAIL, ""),
                new RegisterRequest("Tester", EMAIL, "a".repeat(16)),
                new RegisterRequest("Tester", EMAIL, "a".repeat(129))
        );
    }

    @Test
    void shouldNotExposeInvalidPasswordInValidationResponse() throws Exception {
        String secret = "short-secret";
        CsrfSession csrf = getCsrf(new MockHttpSession());

        MvcResult result = mockMvc.perform(post("/auth/register")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("Tester", EMAIL, secret))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("password")))
                .andReturn();

        assertFalse(result.getResponse().getContentAsString().contains(secret));
    }

    @Test
    void shouldLoginPersistAuthenticationAndRotateSessionId() throws Exception {
        UserResponse registered = authService.register("Tester", EMAIL, PASSWORD);
        CsrfSession csrf = getCsrf(new MockHttpSession());
        String oldSessionId = csrf.session().getId();

        mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(EMAIL, PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(registered.id()))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        assertNotEquals(oldSessionId, csrf.session().getId());
        assertCurrentUser(csrf.session(), registered.id());
        assertOldCsrfRejectedAndFreshTokenAccepted(csrf);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tester@example.com", "unknown@example.com"})
    void shouldReturnGeneric401ForInvalidCredentials(String email) throws Exception {
        authService.register("Tester", EMAIL, PASSWORD);
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        mockMvc.perform(get("/auth/me").session(csrf.session()))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @MethodSource("invalidLogins")
    void shouldReturn400ForInvalidLogin(LoginRequest request) throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    static Stream<LoginRequest> invalidLogins() {
        return Stream.of(
                new LoginRequest("", PASSWORD),
                new LoginRequest("invalid-email", PASSWORD),
                new LoginRequest(EMAIL, ""),
                new LoginRequest(EMAIL, "a".repeat(129))
        );
    }

    @Test
    void shouldRejectOversizedLoginPasswordWithoutExposingIt() throws Exception {
        String password = "s".repeat(129);
        CsrfSession csrf = getCsrf(new MockHttpSession());

        MvcResult result = mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(EMAIL, password))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("password")))
                .andReturn();
        assertFalse(result.getResponse().getContentAsString().contains(password));
    }

    @Test
    void shouldAllowLoginWithMaximumLengthPassword() throws Exception {
        String password = "p".repeat(128);
        UserResponse registered = authService.register("Tester", EMAIL, password);
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(EMAIL, password))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(registered.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/login", "/auth/register"})
    void shouldBlockAuthenticationRequestsAfterThirtyAttempts(String endpoint) throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());
        String clientIp = "192.0.2.100";

        // An invalid body exercises the real filter and controller validation without expensive password hashing.
        for (int attempt = 0; attempt < 30; attempt++) {
            mockMvc.perform(post(endpoint).servletPath(endpoint)
                            .with(request -> { request.setRemoteAddr(clientIp); return request; })
                            .session(csrf.session()).header(csrf.headerName(), csrf.token())
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }

        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(post(endpoint).servletPath(endpoint)
                            .with(request -> { request.setRemoteAddr(clientIp); return request; })
                            .session(csrf.session()).header(csrf.headerName(), csrf.token())
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", org.hamcrest.Matchers.matchesPattern("[1-9][0-9]*")));
        }

        assertEquals(0, userRepository.count());
        assertEquals(0, credentialsRepository.count());
    }

    @Test
    void shouldReturn401WhenCurrentUserIsRequestedWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldReturn404WhenSessionUserNoLongerExists() throws Exception {
        UserResponse registered = authService.register("Tester", EMAIL, PASSWORD);
        MockHttpSession session = login(EMAIL);
        credentialsRepository.deleteById(registered.id());
        userRepository.deleteById(registered.id());

        mockMvc.perform(get("/auth/me").session(session))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldKeepAuthenticatedSessionsSeparate() throws Exception {
        UserResponse first = authService.register("Tester", EMAIL, PASSWORD);
        UserResponse second = authService.register("Other", "other@example.com", PASSWORD);
        MockHttpSession firstSession = login(EMAIL);
        MockHttpSession secondSession = login("other@example.com");

        assertCurrentUser(firstSession, first.id());
        assertCurrentUser(secondSession, second.id());
        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldLogoutInvalidateSessionAndDeleteCookie() throws Exception {
        UserResponse registered = authService.register("Tester", EMAIL, PASSWORD);
        MockHttpSession session = login(EMAIL);
        assertCurrentUser(session, registered.id());
        CsrfSession csrf = getCsrf(session);

        mockMvc.perform(post("/auth/logout")
                        .session(session).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge("JSESSIONID", 0));

        assertTrue(session.isInvalid());
        mockMvc.perform(get("/auth/me").session(session))
                .andExpect(status().isUnauthorized());
        assertTrue(userRepository.existsById(registered.id()));
        assertEquals(1, credentialsRepository.count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/register", "/auth/login", "/auth/logout"})
    void shouldRejectMissingCsrfToken(String endpoint) throws Exception {
        mockMvc.perform(post(endpoint)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isForbidden());

        assertEquals(0, userRepository.count());
        assertEquals(0, credentialsRepository.count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/register", "/auth/login", "/auth/logout"})
    void shouldRejectInvalidCsrfToken(String endpoint) throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());

        mockMvc.perform(post(endpoint)
                        .session(csrf.session()).header(csrf.headerName(), "invalid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isForbidden());

        assertEquals(0, userRepository.count());
        assertEquals(0, credentialsRepository.count());
    }

    @Test
    void shouldKeepSessionAuthenticatedWhenLogoutHasNoCsrfToken() throws Exception {
        UserResponse registered = authService.register("Tester", EMAIL, PASSWORD);
        MockHttpSession session = login(EMAIL);

        mockMvc.perform(post("/auth/logout").session(session))
                .andExpect(status().isForbidden());

        assertFalse(session.isInvalid());
        assertCurrentUser(session, registered.id());
    }

    @Test
    void shouldRejectCsrfTokenFromAnotherSession() throws Exception {
        CsrfSession first = getCsrf(new MockHttpSession());
        CsrfSession second = getCsrf(new MockHttpSession());

        mockMvc.perform(post("/auth/register")
                        .session(second.session()).header(first.headerName(), first.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRegistration())))
                .andExpect(status().isForbidden());

        assertEquals(0, userRepository.count());
        assertEquals(0, credentialsRepository.count());
    }

    private RegisterRequest validRegistration() {
        return new RegisterRequest("Tester", EMAIL, PASSWORD);
    }

    private MockHttpSession login(String email) throws Exception {
        CsrfSession csrf = getCsrf(new MockHttpSession());
        MvcResult result = mockMvc.perform(post("/auth/login")
                        .session(csrf.session()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void assertCurrentUser(MockHttpSession session, long userId) throws Exception {
        mockMvc.perform(get("/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    private void assertOldCsrfRejectedAndFreshTokenAccepted(CsrfSession oldCsrf) throws Exception {
        mockMvc.perform(post("/auth/logout")
                        .session(oldCsrf.session()).header(oldCsrf.headerName(), oldCsrf.token()))
                .andExpect(status().isForbidden());
        assertFalse(oldCsrf.session().isInvalid());

        CsrfSession freshCsrf = getCsrf(oldCsrf.session());
        mockMvc.perform(post("/auth/logout")
                        .session(freshCsrf.session()).header(freshCsrf.headerName(), freshCsrf.token()))
                .andExpect(status().isNoContent());
        assertTrue(freshCsrf.session().isInvalid());
    }

    private CsrfSession getCsrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.headerName").isNotEmpty())
                .andExpect(jsonPath("$.parameterName").isNotEmpty())
                .andReturn();
        var body = objectMapper.readTree(result.getResponse().getContentAsString());
        return new CsrfSession((MockHttpSession) result.getRequest().getSession(false),
                body.get("headerName").asText(), body.get("parameterName").asText(), body.get("token").asText());
    }

    private record CsrfSession(MockHttpSession session, String headerName, String parameterName, String token) {
    }
}

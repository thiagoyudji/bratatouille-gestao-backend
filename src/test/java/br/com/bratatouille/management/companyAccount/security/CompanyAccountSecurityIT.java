package br.com.bratatouille.management.companyAccount.security;

import br.com.bratatouille.management.auth.dto.LoginRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Conta da Empresa is financial surface: every endpoint is ADMIN-only,
 * including the reads (same rule as /api/financial/**). Users are seeded
 * directly because the one-shot admin bootstrap is already completed in
 * the shared test database.
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class CompanyAccountSecurityIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String loginToken(String username, UserRole role) throws Exception {
        authUserRepository.save(new AuthUser(username, passwordEncoder.encode("secret123"), role));

        String body = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, "secret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("token").asText();
    }

    @Test
    void anonymousCannotReadTheAccount() throws Exception {
        mockMvc.perform(get("/api/company-account"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/company-account/movements"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void employeeCannotReadOrPostToTheAccount() throws Exception {
        String employee = loginToken("acc-employee", UserRole.EMPLOYEE);

        mockMvc.perform(get("/api/company-account")
                        .header("Authorization", "Bearer " + employee))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/company-account/movements")
                        .header("Authorization", "Bearer " + employee))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/company-account/opening-balance")
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"movementDate\":\"2026-12-01\",\"amount\":100.00}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/company-account/adjustments")
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"movementDate\":\"2026-12-01\",\"direction\":\"ENTRY\",\"amount\":10.00,\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanReadAndPostToTheAccount() throws Exception {
        String admin = loginToken("acc-admin", UserRole.ADMIN);

        mockMvc.perform(get("/api/company-account")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/company-account/opening-balance")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"movementDate\":\"2026-12-01\",\"amount\":250.00}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/company-account/movements")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
    }
}

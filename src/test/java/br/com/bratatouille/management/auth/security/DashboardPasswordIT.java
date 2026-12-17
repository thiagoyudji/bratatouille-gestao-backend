package br.com.bratatouille.management.auth.security;

import br.com.bratatouille.management.auth.dto.BootstrapAdminRequest;
import br.com.bratatouille.management.auth.dto.ChangeOwnPasswordRequest;
import br.com.bratatouille.management.auth.dto.CreateDashboardUserRequest;
import br.com.bratatouille.management.auth.dto.LoginRequest;
import br.com.bratatouille.management.auth.dto.ResetDashboardUserPasswordRequest;
import br.com.bratatouille.management.auth.entity.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class DashboardPasswordIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void changeOwnPasswordWithCorrectCurrentPasswordAllowsLoginWithNewPassword() throws Exception {
        String token = bootstrapAdmin("pwadmin1", "secret123");

        mockMvc.perform(put("/api/auth/dashboard/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChangeOwnPasswordRequest("secret123", "newsecret456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("pwadmin1"));

        login("pwadmin1", "newsecret456");

        mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("pwadmin1", "secret123"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changeOwnPasswordWithWrongCurrentPasswordIsRefused() throws Exception {
        String token = bootstrapAdmin("pwadmin2", "secret123");

        mockMvc.perform(put("/api/auth/dashboard/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChangeOwnPasswordRequest("wrongpass", "newsecret456"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("AUTH_CURRENT_PASSWORD_MISMATCH"));

        login("pwadmin2", "secret123");
    }

    @Test
    void anonymousChangeOwnPasswordIsRejected() throws Exception {
        mockMvc.perform(put("/api/auth/dashboard/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChangeOwnPasswordRequest("secret123", "newsecret456"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCanResetAnotherDashboardUsersPassword() throws Exception {
        String adminToken = bootstrapAdmin("pwadmin3", "secret123");
        createDashboardUser(adminToken, "pwemployee1", "secret123", UserRole.EMPLOYEE);
        long employeeId = findUserId(adminToken, "pwemployee1");

        mockMvc.perform(put("/api/auth/dashboard/users/{id}/password", employeeId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetDashboardUserPasswordRequest("resetpass789"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("pwemployee1"));

        login("pwemployee1", "resetpass789");

        mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("pwemployee1", "secret123"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void employeeCannotResetAnotherUsersPassword() throws Exception {
        String adminToken = bootstrapAdmin("pwadmin4", "secret123");
        createDashboardUser(adminToken, "pwemployee2", "secret123", UserRole.EMPLOYEE);
        long adminId = findUserId(adminToken, "pwadmin4");
        String employeeToken = login("pwemployee2", "secret123");

        mockMvc.perform(put("/api/auth/dashboard/users/{id}/password", adminId)
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetDashboardUserPasswordRequest("resetpass789"))))
                .andExpect(status().isForbidden());

        login("pwadmin4", "secret123");
    }

    @Test
    void resetOfNonexistentDashboardUserReturnsNotFound() throws Exception {
        String adminToken = bootstrapAdmin("pwadmin5", "secret123");

        mockMvc.perform(put("/api/auth/dashboard/users/{id}/password", 999999L)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetDashboardUserPasswordRequest("resetpass789"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void tooShortNewPasswordIsRefusedOnChangeAndReset() throws Exception {
        String adminToken = bootstrapAdmin("pwadmin6", "secret123");
        createDashboardUser(adminToken, "pwemployee3", "secret123", UserRole.EMPLOYEE);
        long employeeId = findUserId(adminToken, "pwemployee3");

        mockMvc.perform(put("/api/auth/dashboard/password")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChangeOwnPasswordRequest("secret123", "abc"))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/auth/dashboard/users/{id}/password", employeeId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ResetDashboardUserPasswordRequest("abc"))))
                .andExpect(status().isBadRequest());

        login("pwadmin6", "secret123");
        login("pwemployee3", "secret123");
    }

    private String bootstrapAdmin(String username, String password) throws Exception {
        String responseBody = mockMvc.perform(post("/api/auth/bootstrap/admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BootstrapAdminRequest(username, password))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token", notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(responseBody).get("token").asText();
    }

    private void createDashboardUser(String adminToken, String username, String password, UserRole role) throws Exception {
        mockMvc.perform(post("/api/auth/dashboard/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateDashboardUserRequest(username, password, role, null))))
                .andExpect(status().isOk());
    }

    private long findUserId(String adminToken, String username) throws Exception {
        String responseBody = mockMvc.perform(get("/api/auth/dashboard/users")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        for (JsonNode user : objectMapper.readTree(responseBody)) {
            if (username.equals(user.get("username").asText())) {
                return user.get("id").asLong();
            }
        }

        throw new IllegalStateException("user not found in dashboard users list: " + username);
    }

    private String login(String username, String password) throws Exception {
        String responseBody = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, password))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token", notNullValue()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(responseBody).get("token").asText();
    }
}

package br.com.bratatouille.management.common;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CORS: a Gestão é acessada pelo túnel SSH (front em 127.0.0.1:13080 chamando a API),
 * então essa origem precisa passar no preflight — sem ela o navegador bloqueia o login
 * e a tela mostra "Serviço indisponível no momento." (incidente de 2026-12-13).
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class CorsConfigIT {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void preflightFromTunnelOriginIsAllowed() throws Exception {
        mockMvc.perform(options("/api/auth/dashboard/login")
                        .header("Origin", "http://127.0.0.1:13080")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type, Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://127.0.0.1:13080"));
    }

    @Test
    void preflightFromLocalhostTunnelOriginIsAllowed() throws Exception {
        mockMvc.perform(options("/api/auth/dashboard/login")
                        .header("Origin", "http://localhost:13080")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type, Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:13080"));
    }

    @Test
    void preflightFromUnknownOriginIsRejected() throws Exception {
        mockMvc.perform(options("/api/auth/dashboard/login")
                        .header("Origin", "https://desconhecido.example.com")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type, Authorization"))
                .andExpect(status().isForbidden());
    }
}

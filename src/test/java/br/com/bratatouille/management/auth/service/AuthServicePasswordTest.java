package br.com.bratatouille.management.auth.service;

import br.com.bratatouille.management.auth.dto.ChangeOwnPasswordRequest;
import br.com.bratatouille.management.auth.dto.ResetDashboardUserPasswordRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.auth.security.JwtService;
import br.com.bratatouille.management.common.error.ApiErrorCode;
import br.com.bratatouille.management.common.error.AuthException;
import br.com.bratatouille.management.customer.repository.CustomerProfileRepository;
import br.com.bratatouille.management.support.builder.AuthUserBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServicePasswordTest {

    @Mock
    private AuthUserRepository authUserRepository;

    @Mock
    private CustomerProfileRepository customerProfileRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @InjectMocks
    private AuthService authService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void changeOwnPasswordEncodesAndSavesNewPassword() {
        AuthUser user = new AuthUserBuilder().withUsername("admin").withRole(UserRole.ADMIN).build();
        authenticateAs("admin");
        when(authUserRepository.findByUsername("admin")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret123", user.getPasswordHash())).thenReturn(true);
        when(passwordEncoder.encode("newsecret456")).thenReturn("new-hash");
        when(authUserRepository.save(user)).thenReturn(user);

        AuthUser result = authService.changeOwnPassword(new ChangeOwnPasswordRequest("secret123", "newsecret456"));

        assertEquals("new-hash", result.getPasswordHash());
        verify(authUserRepository).save(user);
    }

    @Test
    void changeOwnPasswordWithWrongCurrentPasswordIsRefusedAndDoesNotSave() {
        AuthUser user = new AuthUserBuilder().withUsername("admin").withRole(UserRole.ADMIN).build();
        authenticateAs("admin");
        when(authUserRepository.findByUsername("admin")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrongpass", user.getPasswordHash())).thenReturn(false);

        AuthException exception = assertThrows(
                AuthException.class,
                () -> authService.changeOwnPassword(new ChangeOwnPasswordRequest("wrongpass", "newsecret456"))
        );

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, exception.getStatus());
        assertEquals(ApiErrorCode.AUTH_CURRENT_PASSWORD_MISMATCH, exception.getCode());
        verify(authUserRepository, never()).save(any());
        verify(passwordEncoder, never()).encode(any());
    }

    @Test
    void resetByAdminEncodesAndSavesTargetPassword() {
        AuthUser admin = new AuthUserBuilder().withUsername("admin").withRole(UserRole.ADMIN).build();
        AuthUser employee = new AuthUserBuilder().withUsername("employee").withRole(UserRole.EMPLOYEE).build();
        authenticateAs("admin");
        when(authUserRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        when(authUserRepository.findById(7L)).thenReturn(Optional.of(employee));
        when(passwordEncoder.encode("resetpass789")).thenReturn("reset-hash");
        when(authUserRepository.save(employee)).thenReturn(employee);

        AuthUser result = authService.resetDashboardUserPassword(7L, new ResetDashboardUserPasswordRequest("resetpass789"));

        assertEquals("reset-hash", result.getPasswordHash());
        verify(authUserRepository).save(employee);
    }

    @Test
    void resetByNonAdminActorIsForbidden() {
        AuthUser employee = new AuthUserBuilder().withUsername("employee").withRole(UserRole.EMPLOYEE).build();
        authenticateAs("employee");
        when(authUserRepository.findByUsername("employee")).thenReturn(Optional.of(employee));

        AuthException exception = assertThrows(
                AuthException.class,
                () -> authService.resetDashboardUserPassword(7L, new ResetDashboardUserPasswordRequest("resetpass789"))
        );

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        assertEquals(ApiErrorCode.FORBIDDEN, exception.getCode());
        verify(authUserRepository, never()).save(any());
    }

    @Test
    void resetOfCustomerAccountIsRefused() {
        AuthUser admin = new AuthUserBuilder().withUsername("admin").withRole(UserRole.ADMIN).build();
        AuthUser customer = new AuthUserBuilder().withUsername("customer").withRole(UserRole.CUSTOMER).build();
        authenticateAs("admin");
        when(authUserRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        when(authUserRepository.findById(9L)).thenReturn(Optional.of(customer));

        assertThrows(
                IllegalArgumentException.class,
                () -> authService.resetDashboardUserPassword(9L, new ResetDashboardUserPasswordRequest("resetpass789"))
        );

        verify(authUserRepository, never()).save(any());
    }

    private void authenticateAs(String username) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(username, null, List.of())
        );
    }
}

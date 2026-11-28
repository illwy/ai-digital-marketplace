package com.aidigital.marketplace.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.identity.application.AdminUserService;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.shared.application.IdempotencyService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.wallet.api.dto.WalletCreditRequest;
import com.aidigital.marketplace.wallet.api.dto.WalletView;
import com.aidigital.marketplace.wallet.application.WalletCreditCommand;
import com.aidigital.marketplace.wallet.application.WalletCreditNos;
import com.aidigital.marketplace.wallet.application.WalletService;

@ExtendWith(MockitoExtension.class)
class AdminUserControllerTest {

    @Mock
    private AdminUserService adminUserService;

    @Mock
    private WalletService walletService;

    @Mock
    private IdempotencyService idempotencyService;

    private AdminUserController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminUserController(adminUserService, walletService, idempotencyService);
    }

    @Test
    void creditRequiresIdempotencyKey() {
        AuthUser admin = admin();
        assertThatThrownBy(() -> controller.credit(admin, 9L, new WalletCreditRequest(100), "  "))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        verify(idempotencyService, never()).run(any(), any(), any(), any(), any(), any(), any());
        verify(walletService, never()).credit(any(WalletCreditCommand.class));
    }

    @Test
    void creditRunsIdempotentlyAndPassesAuditFields() {
        AuthUser admin = admin();
        WalletCreditRequest request = new WalletCreditRequest(100);
        WalletView expected = new WalletView(9L, 100);
        when(idempotencyService.run(
                        eq("key-1"),
                        eq("ADMIN_WALLET_CREDIT"),
                        eq(1L),
                        eq(9L),
                        eq(request),
                        eq(WalletView.class),
                        any()))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    Supplier<WalletView> action = invocation.getArgument(6);
                    return action.get();
                });
        when(walletService.credit(any(WalletCreditCommand.class))).thenReturn(expected);

        WalletView view = controller.credit(admin, 9L, request, "key-1").data();

        assertThat(view).isEqualTo(expected);
        ArgumentCaptor<WalletCreditCommand> captor = ArgumentCaptor.forClass(WalletCreditCommand.class);
        verify(walletService).credit(captor.capture());
        WalletCreditCommand command = captor.getValue();
        assertThat(command.userId()).isEqualTo(9L);
        assertThat(command.amountFen()).isEqualTo(100);
        assertThat(command.type()).isEqualTo("CREDIT");
        assertThat(command.operatorUserId()).isEqualTo(1L);
        assertThat(command.source()).isEqualTo("ADMIN");
        assertThat(command.idempotencyKey()).isEqualTo("key-1");
        assertThat(command.bizNo()).isEqualTo(WalletCreditNos.adminCredit(1L, 9L, "key-1"));
        assertThat(command.remark()).isEqualTo("管理员入账");
    }

    @Test
    void malformedClientKeyReturns422BeforeWalletMutation() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.aidigital.marketplace.shared.web.GlobalExceptionHandler())
                .setCustomArgumentResolvers(new org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver())
                .build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(admin(), null, admin().getAuthorities()));
        try {
            for (String invalid : List.of("a b", "a b", "key	", "x".repeat(129))) {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/api/v1/admin/users/9/wallet-credits")
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"amountFen\":100}")
                                .header("Idempotency-Key", invalid))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnprocessableEntity())
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error.code").value("IDEMPOTENCY_KEY_INVALID"));
            }
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verify(walletService, never()).credit(any(WalletCreditCommand.class));
    }

    private static AuthUser admin() {
        return new AuthUser(1L, "admin", "hash", "管理员", true, List.of("ADMIN"));
    }
}

package com.aidigital.marketplace.identity.api;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.identity.api.dto.AdminUserView;
import com.aidigital.marketplace.identity.api.dto.UserStatusRequest;
import com.aidigital.marketplace.identity.application.AdminUserService;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.shared.application.IdempotencyService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.DataResponse;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.aidigital.marketplace.wallet.api.dto.WalletCreditRequest;
import com.aidigital.marketplace.wallet.api.dto.WalletView;
import com.aidigital.marketplace.wallet.application.WalletCreditCommand;
import com.aidigital.marketplace.wallet.application.WalletCreditNos;
import com.aidigital.marketplace.wallet.application.WalletService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final AdminUserService adminUserService;
    private final WalletService walletService;

    private final IdempotencyService idempotencyService;

    public AdminUserController(
            AdminUserService adminUserService, WalletService walletService, IdempotencyService idempotencyService) {
        this.adminUserService = adminUserService;
        this.walletService = walletService;
        this.idempotencyService = idempotencyService;
    }

    @GetMapping
    public ListResponse<AdminUserView> list(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return adminUserService.list(username, status, page, pageSize);
    }

    @PostMapping("/{id}/status")
    public DataResponse<AdminUserView> status(@PathVariable Long id, @Valid @RequestBody UserStatusRequest request) {
        return new DataResponse<>(adminUserService.updateStatus(id, request.status()));
    }

    @PostMapping("/{id}/wallet-credits")
    public DataResponse<WalletView> credit(
            @AuthenticationPrincipal AuthUser admin,
            @PathVariable Long id,
            @Valid @RequestBody WalletCreditRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        WalletView view = idempotencyService.run(
                key,
                "ADMIN_WALLET_CREDIT",
                admin.getId(),
                id,
                request,
                WalletView.class,
                () -> walletService.credit(new WalletCreditCommand(
                        id,
                        request.amountFen(),
                        "CREDIT",
                        WalletCreditNos.adminCredit(admin.getId(), id, key),
                        "管理员入账",
                        admin.getId(),
                        "ADMIN",
                        key)));
        return new DataResponse<>(view);
    }

    private String requireIdempotencyKey(String idempotencyKey) {
        String key = IdempotencyService.normalizeClientKey(idempotencyKey);
        if (key == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "管理员入账必须提供幂等键");
        }
        return key;
    }
}

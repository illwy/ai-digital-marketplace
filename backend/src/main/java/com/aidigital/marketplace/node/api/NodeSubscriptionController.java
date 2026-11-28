package com.aidigital.marketplace.node.api;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.node.api.dto.NodeSubscriptionView;
import com.aidigital.marketplace.node.application.NodeProvisioningService;
import com.aidigital.marketplace.order.api.dto.OrderView;
import com.aidigital.marketplace.shared.application.IdempotencyService;
import com.aidigital.marketplace.shared.web.DataResponse;

@RestController
@RequestMapping("/api/v1/node-subscriptions")
public class NodeSubscriptionController {

    private final NodeProvisioningService nodeProvisioningService;
    private final IdempotencyService idempotencyService;

    public NodeSubscriptionController(NodeProvisioningService nodeProvisioningService, IdempotencyService idempotencyService) {
        this.nodeProvisioningService = nodeProvisioningService;
        this.idempotencyService = idempotencyService;
    }

    @GetMapping
    public DataResponse<List<NodeSubscriptionView>> list(@AuthenticationPrincipal AuthUser user) {
        return new DataResponse<>(nodeProvisioningService.listMine(user.getId()));
    }

    @GetMapping("/{id}")
    public DataResponse<NodeSubscriptionView> detail(
            @AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return new DataResponse<>(nodeProvisioningService.getMine(user.getId(), id));
    }

    @PostMapping("/{id}/renew")
    public DataResponse<OrderView> renew(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        OrderView order = idempotencyService.run(
                idempotencyKey,
                "RENEW_NODE_SUBSCRIPTION",
                user.getId(),
                id,
                id,
                OrderView.class,
                () -> nodeProvisioningService.createRenewalOrder(user.getId(), id));
        return new DataResponse<>(order);
    }
}

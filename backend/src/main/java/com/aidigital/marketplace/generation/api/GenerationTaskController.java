package com.aidigital.marketplace.generation.api;

import java.util.List;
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

import com.aidigital.marketplace.generation.api.dto.CreateGenerationTaskRequest;
import com.aidigital.marketplace.generation.api.dto.GenerationTaskView;
import com.aidigital.marketplace.generation.application.GenerationTaskService;
import com.aidigital.marketplace.identity.security.AuthUser;
import com.aidigital.marketplace.shared.application.IdempotencyService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.DataResponse;
import com.aidigital.marketplace.shared.web.ListResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/generation-tasks")
public class GenerationTaskController {

    private final GenerationTaskService taskService;
    private final IdempotencyService idempotencyService;

    public GenerationTaskController(GenerationTaskService taskService, IdempotencyService idempotencyService) {
        this.taskService = taskService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping
    public DataResponse<GenerationTaskView> create(
            @AuthenticationPrincipal AuthUser user,
            @Valid @RequestBody CreateGenerationTaskRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        String key = IdempotencyService.normalizeClientKey(idempotencyKey);
        if (idempotencyKey != null && key == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_INVALID", "幂等键格式或长度无效");
        }
        String scopedKey = key == null ? null
                : idempotencyService.hashBody(List.of("CREATE_GENERATION_TASK", user.getId(), key));
        GenerationTaskView view = idempotencyService.run(
                scopedKey,
                request,
                GenerationTaskView.class,
                () -> taskService.create(user.getId(), request));
        return new DataResponse<>(view);
    }

    @GetMapping
    public ListResponse<GenerationTaskView> list(
            @AuthenticationPrincipal AuthUser user,
            @RequestParam(required = false) String mediaType,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return taskService.listMine(user.getId(), mediaType, status, page, pageSize);
    }

    @GetMapping("/{id}")
    public DataResponse<GenerationTaskView> detail(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return new DataResponse<>(taskService.getMine(user.getId(), id));
    }

    @PostMapping("/{id}/cancel")
    public DataResponse<GenerationTaskView> cancel(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return new DataResponse<>(taskService.cancel(user.getId(), id));
    }
}

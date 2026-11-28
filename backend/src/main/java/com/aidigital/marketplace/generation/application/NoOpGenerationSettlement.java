package com.aidigital.marketplace.generation.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.aidigital.marketplace.generation.domain.GenerationSettlementStatus;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

@Component
@Primary
public class NoOpGenerationSettlement implements GenerationSettlement {

    private static final Logger log = LoggerFactory.getLogger(NoOpGenerationSettlement.class);

    @Override
    public void quote(GenerationTaskEntity task) {
        // TODO: call wallet reserve when generation billing is enabled.
        task.setSettlementStatus(GenerationSettlementStatus.QUOTED.name());
        log.info("Generation settlement skipped for taskNo={} quotedPriceFen={}", task.getTaskNo(), task.getQuotedPriceFen());
    }

    @Override
    public void capture(GenerationTaskEntity task) {
        // TODO: capture reserved wallet debit after SUCCEEDED.
        log.info("Generation capture skipped for taskNo={}", task.getTaskNo());
    }

    @Override
    public void release(GenerationTaskEntity task) {
        // TODO: release reserved wallet debit after FAILED/CANCELLED.
        log.info("Generation release skipped for taskNo={}", task.getTaskNo());
    }
}

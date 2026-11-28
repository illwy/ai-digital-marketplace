package com.aidigital.marketplace.generation.application;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

/**
 * Pricing/settlement seam. Phase 1 does not debit wallet.
 * TODO: reserve/capture/release against wallet when billing is confirmed.
 */
public interface GenerationSettlement {

    void quote(GenerationTaskEntity task);

    void capture(GenerationTaskEntity task);

    void release(GenerationTaskEntity task);
}


package com.aidigital.marketplace.generation.infrastructure.adapter;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

public record MediaSubmitCommand(
        GenerationProviderEntity provider,
        GenerationModelEntity model,
        GenerationTaskEntity task,
        String credential) {}


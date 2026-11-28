package com.aidigital.marketplace.generation.infrastructure.adapter;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationModelEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.aidigital.marketplace.generation.infrastructure.entity.GenerationTaskEntity;

public record MediaCancelCommand(
        GenerationProviderEntity provider,
        GenerationModelEntity model,
        GenerationTaskEntity task,
        String credential) {}


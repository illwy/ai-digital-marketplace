package com.aidigital.marketplace.generation.infrastructure.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.aidigital.marketplace.generation.infrastructure.entity.GenerationProviderEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

@Mapper
public interface GenerationProviderMapper extends BaseMapper<GenerationProviderEntity> {}


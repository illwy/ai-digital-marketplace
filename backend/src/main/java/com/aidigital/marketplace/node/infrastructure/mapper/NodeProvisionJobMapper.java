package com.aidigital.marketplace.node.infrastructure.mapper;

import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface NodeProvisionJobMapper extends BaseMapper<NodeProvisionJobEntity> {
    @Insert("INSERT INTO node_subscription_publication_sequence(user_id, version) "
            + "VALUES(#{userId}, LAST_INSERT_ID(GREATEST(1, #{minimumVersion} + 1))) "
            + "ON DUPLICATE KEY UPDATE version=LAST_INSERT_ID(GREATEST(version + 1, #{minimumVersion} + 1))")
    int incrementPublicationVersion(@Param("userId") Long userId, @Param("minimumVersion") Long minimumVersion);

    @Select("SELECT LAST_INSERT_ID()")
    long getIncrementedPublicationVersion();
}

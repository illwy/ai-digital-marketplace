package com.aidigital.marketplace.node.infrastructure.mapper;

import java.time.LocalDateTime;

import com.aidigital.marketplace.node.infrastructure.entity.NodeProvisionJobEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface NodeProvisionJobMapper extends BaseMapper<NodeProvisionJobEntity> {
    @Insert("INSERT INTO node_subscription_publication_sequence(user_id, version) "
            + "VALUES(#{userId}, LAST_INSERT_ID(GREATEST(1, #{minimumVersion} + 1))) "
            + "ON DUPLICATE KEY UPDATE version=LAST_INSERT_ID(GREATEST(version + 1, #{minimumVersion} + 1))")
    int incrementPublicationVersion(@Param("userId") Long userId, @Param("minimumVersion") Long minimumVersion);

    @Select("SELECT LAST_INSERT_ID()")
    long getIncrementedPublicationVersion();

    @Insert("INSERT IGNORE INTO node_subscription_publication_sequence(user_id, version, entitlement_revision) "
            + "VALUES(#{userId}, 0, 0)")
    int ensureUserCoordinationRow(@Param("userId") Long userId);

    @Update("UPDATE node_subscription_publication_sequence "
            + "SET coordinator_owner = #{owner}, coordinator_token = #{token}, coordinator_until = #{leaseUntil} "
            + "WHERE user_id = #{userId} "
            + "AND (coordinator_until IS NULL OR coordinator_until <= #{now} OR coordinator_token = #{token})")
    int acquireUserCoordinatorLease(
            @Param("userId") Long userId,
            @Param("owner") String owner,
            @Param("token") String token,
            @Param("leaseUntil") LocalDateTime leaseUntil,
            @Param("now") LocalDateTime now);

    @Update("UPDATE node_subscription_publication_sequence "
            + "SET coordinator_until = #{leaseUntil} "
            + "WHERE user_id = #{userId} AND coordinator_token = #{token} AND coordinator_until > #{now}")
    int renewUserCoordinatorLease(
            @Param("userId") Long userId,
            @Param("token") String token,
            @Param("leaseUntil") LocalDateTime leaseUntil,
            @Param("now") LocalDateTime now);

    @Update("UPDATE node_subscription_publication_sequence "
            + "SET coordinator_owner = NULL, coordinator_token = NULL, coordinator_until = NULL "
            + "WHERE user_id = #{userId} AND coordinator_token = #{token}")
    int releaseUserCoordinatorLease(@Param("userId") Long userId, @Param("token") String token);

    @Select("SELECT entitlement_revision FROM node_subscription_publication_sequence WHERE user_id = #{userId}")
    Long getEntitlementRevision(@Param("userId") Long userId);

    @Select("SELECT entitlement_revision FROM node_subscription_publication_sequence WHERE user_id = #{userId} FOR UPDATE")
    Long lockEntitlementRevision(@Param("userId") Long userId);

    @Insert("INSERT INTO node_subscription_publication_sequence(user_id, version, entitlement_revision) "
            + "VALUES(#{userId}, 0, 1) "
            + "ON DUPLICATE KEY UPDATE entitlement_revision = entitlement_revision + 1")
    int bumpEntitlementRevision(@Param("userId") Long userId);
}

package com.aidigital.marketplace.wallet.application;

import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.wallet.api.dto.WalletView;
import com.aidigital.marketplace.wallet.infrastructure.entity.WalletEntity;
import com.aidigital.marketplace.wallet.infrastructure.entity.WalletLogEntity;
import com.aidigital.marketplace.wallet.infrastructure.mapper.WalletLogMapper;
import com.aidigital.marketplace.wallet.infrastructure.mapper.WalletMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

@Service
public class WalletService {

    private final WalletMapper walletMapper;
    private final WalletLogMapper walletLogMapper;

    private final boolean sandboxCreditsEnabled;

    public WalletService(
            WalletMapper walletMapper,
            WalletLogMapper walletLogMapper,
            @Value("${app.wallet.sandbox-credits-enabled:false}") boolean sandboxCreditsEnabled) {
        this.walletMapper = walletMapper;
        this.walletLogMapper = walletLogMapper;
        this.sandboxCreditsEnabled = sandboxCreditsEnabled;
    }

    @Transactional
    public void createForUser(Long userId) {
        if (find(userId) != null) {
            return;
        }
        WalletEntity wallet = new WalletEntity();
        wallet.setUserId(userId);
        wallet.setBalanceFen(0);
        wallet.setUpdatedAt(LocalDateTime.now());
        walletMapper.insert(wallet);
    }

    public WalletView get(Long userId) {
        WalletEntity wallet = require(userId);
        return new WalletView(wallet.getUserId(), wallet.getBalanceFen());
    }

    @Transactional
    public WalletView credit(Long userId, int amountFen, String type, String bizNo, String remark) {
        return credit(WalletCreditCommand.of(userId, amountFen, type, bizNo, remark));
    }

    @Transactional
    public WalletView credit(WalletCreditCommand command) {
        if (command.amountFen() <= 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WALLET_AMOUNT_INVALID", "入账金额必须大于 0");
        }
        if ("SANDBOX_TOPUP".equals(command.type()) && !sandboxCreditsEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SANDBOX_CREDITS_DISABLED", "演示充值已关闭");
        }
        if ("CREDIT".equals(command.type()) && command.operatorUserId() == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WALLET_OPERATOR_REQUIRED", "管理员入账必须记录操作者");
        }
        String bizNo = requireBizNo(command.type(), command.bizNo());
        createForUser(command.userId());
        WalletEntity before = lock(command.userId());
        WalletLogEntity existing = findByBizNo(bizNo);
        if (existing != null) {
            return replay(command, existing);
        }
        int updated = walletMapper.credit(command.userId(), command.amountFen());
        if (updated != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "WALLET_CREDIT_FAILED", "钱包入账失败");
        }
        WalletEntity after = require(command.userId());
        writeLog(
                after,
                command.amountFen(),
                before.getBalanceFen(),
                after.getBalanceFen(),
                command.type(),
                bizNo,
                command.remark(),
                command.operatorUserId(),
                command.source(),
                command.idempotencyKey());
        return new WalletView(command.userId(), after.getBalanceFen());
    }

    @Transactional
    public WalletView debit(Long userId, int amountFen, String bizNo, String remark) {
        createForUser(userId);
        WalletEntity before = lock(userId);
        int updated = walletMapper.debit(userId, amountFen);
        if (updated != 1) {
            throw new ApiException(HttpStatus.CONFLICT, "WALLET_INSUFFICIENT", "钱包余额不足");
        }
        WalletEntity after = require(userId);
        writeLog(after, -amountFen, before.getBalanceFen(), after.getBalanceFen(), "DEBIT", bizNo, remark, null, null, null);
        return new WalletView(userId, after.getBalanceFen());
    }

    private void writeLog(
            WalletEntity wallet,
            int changeFen,
            int before,
            int after,
            String type,
            String bizNo,
            String remark,
            Long operatorUserId,
            String source,
            String idempotencyKey) {
        WalletLogEntity log = new WalletLogEntity();
        log.setWalletId(wallet.getId());
        log.setUserId(wallet.getUserId());
        log.setChangeFen(changeFen);
        log.setBalanceBeforeFen(before);
        log.setBalanceAfterFen(after);
        log.setType(type);
        log.setBizNo(bizNo);
        log.setRemark(remark);
        log.setOperatorUserId(operatorUserId);
        log.setSource(source);
        log.setIdempotencyKey(idempotencyKey);
        log.setCreatedAt(LocalDateTime.now());
        walletLogMapper.insert(log);
    }

    private String requireBizNo(String type, String bizNo) {
        if (bizNo != null && !bizNo.isBlank()) {
            return bizNo;
        }
        if ("CREDIT".equals(type)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WALLET_BIZ_NO_REQUIRED", "管理员入账必须提供业务号");
        }
        return null;
    }

    private WalletView replay(WalletCreditCommand command, WalletLogEntity existing) {
        if (!existing.getUserId().equals(command.userId())
                || existing.getChangeFen() != command.amountFen()
                || !existing.getType().equals(command.type())) {
            throw new ApiException(HttpStatus.CONFLICT, "WALLET_BIZ_NO_REUSED", "业务号已用于不同入账");
        }
        return new WalletView(command.userId(), existing.getBalanceAfterFen());
    }

    private WalletLogEntity findByBizNo(String bizNo) {
        if (bizNo == null || bizNo.isBlank()) {
            return null;
        }
        return walletLogMapper.selectOne(new LambdaQueryWrapper<WalletLogEntity>().eq(WalletLogEntity::getBizNo, bizNo));
    }

    private WalletEntity lock(Long userId) {
        WalletEntity wallet = walletMapper.lockByUserId(userId);
        if (wallet == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "WALLET_NOT_FOUND", "钱包不存在");
        }
        return wallet;
    }

    private WalletEntity require(Long userId) {
        WalletEntity wallet = find(userId);
        if (wallet == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "WALLET_NOT_FOUND", "钱包不存在");
        }
        return wallet;
    }

    private WalletEntity find(Long userId) {
        return walletMapper.selectOne(new LambdaQueryWrapper<WalletEntity>().eq(WalletEntity::getUserId, userId));
    }
}

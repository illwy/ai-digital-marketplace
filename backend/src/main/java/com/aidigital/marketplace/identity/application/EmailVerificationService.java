package com.aidigital.marketplace.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import com.aidigital.marketplace.identity.infrastructure.entity.UserEntity;
import com.aidigital.marketplace.identity.infrastructure.mapper.UserMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import jakarta.mail.internet.MimeMessage;

@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    public static final String CODE_KEY_PREFIX = "marketplace:email-code:";
    private static final String RATE_KEY_PREFIX = "marketplace:email-send:";
    private static final String DAILY_KEY_PREFIX = "marketplace:email-send-day:";
    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final Duration SEND_INTERVAL = Duration.ofSeconds(60);
    private static final Duration DAILY_WINDOW = Duration.ofHours(24);
    private static final int DAILY_MAX = 8;

    private final SecureRandom random = new SecureRandom();
    private final StringRedisTemplate redis;
    private final JavaMailSender mailSender;
    private final UserMapper userMapper;
    private final String mailHost;
    private final String mailUsername;
    private final String from;
    private final boolean isolated;

    public EmailVerificationService(
            StringRedisTemplate redis,
            JavaMailSender mailSender,
            UserMapper userMapper,
            @Value("${spring.mail.host:}") String mailHost,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${app.mail.from:}") String from,
            @Value("${app.runtime.isolated:false}") boolean isolated) {
        this.redis = redis;
        this.mailSender = mailSender;
        this.userMapper = userMapper;
        this.mailHost = mailHost == null ? "" : mailHost.trim();
        this.mailUsername = mailUsername == null ? "" : mailUsername.trim();
        this.from = from == null ? "" : from.trim();
        this.isolated = isolated;
    }

    public void send(String rawEmail) {
        String email = normalize(rawEmail);
        UserEntity existing = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getEmail, email));
        if (existing != null) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "邮箱已注册");
        }
        Boolean acquired = redis.opsForValue().setIfAbsent(RATE_KEY_PREFIX + email, "1", SEND_INTERVAL);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_CODE_TOO_FREQUENT", "验证码发送过于频繁，请稍后再试");
        }
        String dayKey = DAILY_KEY_PREFIX + email;
        Long sentToday = redis.opsForValue().increment(dayKey);
        if (sentToday != null && sentToday == 1L) {
            redis.expire(dayKey, DAILY_WINDOW);
        }
        if (sentToday != null && sentToday > DAILY_MAX) {
            redis.delete(RATE_KEY_PREFIX + email);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_CODE_DAILY_LIMIT", "该邮箱今日验证码次数已用完");
        }
        String code = String.format("%06d", random.nextInt(1_000_000));
        redis.opsForValue().set(CODE_KEY_PREFIX + email, code, CODE_TTL);
        if (mailHost.isBlank()) {
            if (!isolated) {
                redis.delete(CODE_KEY_PREFIX + email);
                redis.delete(RATE_KEY_PREFIX + email);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED", "邮件服务未配置");
            }
            log.info("Skipped SMTP for {}; verification code stored in Redis", mask(email));
            return;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(resolveFrom(), "钥市");
            helper.setTo(email);
            helper.setSubject("钥市注册验证码");
            helper.setText("您的注册验证码是：" + code + "，5 分钟内有效。如非本人操作请忽略本邮件。", false);
            mailSender.send(message);
        } catch (Exception ex) {
            redis.delete(CODE_KEY_PREFIX + email);
            redis.delete(RATE_KEY_PREFIX + email);
            log.warn("Failed to send registration email to {}: {}", mask(email), ex.toString());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_SEND_FAILED", "邮件发送失败，请稍后重试");
        }
    }

    public void assertValid(String rawEmail, String code) {
        String email = normalize(rawEmail);
        String expected = redis.opsForValue().get(CODE_KEY_PREFIX + email);
        if (expected == null || !constantEquals(expected, code)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_EMAIL_CODE", "邮箱验证码无效或已过期");
        }
    }

    public void consume(String rawEmail) {
        redis.delete(CODE_KEY_PREFIX + normalize(rawEmail));
    }

    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String resolveFrom() {
        if (!from.isBlank()) {
            return from;
        }
        if (!mailUsername.isBlank()) {
            return mailUsername;
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED", "邮件服务未配置发件人");
    }

    private static boolean constantEquals(String left, String right) {
        byte[] a = left.getBytes(StandardCharsets.UTF_8);
        byte[] b = right.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + email.substring(Math.max(at, 0));
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}

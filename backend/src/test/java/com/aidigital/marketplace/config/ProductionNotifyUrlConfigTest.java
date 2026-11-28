package com.aidigital.marketplace.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class ProductionNotifyUrlConfigTest {

    @Test
    void alipayNotifyDefaultsToTheFinalWwwHost() throws Exception {
        String compose = read("docker/docker-compose.prod.yml");
        String production = read("backend/src/main/resources/application-prod.yml");
        String example = read(".env.example");
        String notify = "https://www.kizuhlab.club/api/v1/payments/notify/alipay";
        assertThat(compose).contains("ALIPAY_NOTIFY_URL: ${ALIPAY_NOTIFY_URL:-" + notify + "}");
        assertThat(production).contains("notify-url: ${ALIPAY_NOTIFY_URL:" + notify + "}");
        assertThat(example).contains("ALIPAY_NOTIFY_URL=" + notify);
        assertThat(compose).doesNotContain("https://kizuhlab.club/api/v1/payments/notify/alipay");
        assertThat(production).doesNotContain("https://kizuhlab.club/api/v1/payments/notify/alipay");
    }

    @Test
    void apexHttpsProxiesPaymentNotifyInsteadOfRedirectingIt() throws Exception {
        String nginx = read("docker/nginx/default.prod.conf");
        int apex = nginx.indexOf("server_name kizuhlab.club;");
        assertThat(apex).isGreaterThan(0);
        int nextServer = nginx.indexOf("server {", apex);
        String block = nginx.substring(apex, nextServer);
        int notify = block.indexOf("location /api/v1/payments/notify/");
        int redirect = block.indexOf("location / {");
        assertThat(notify).isGreaterThanOrEqualTo(0);
        assertThat(redirect).isGreaterThan(notify);
        assertThat(block.substring(notify, redirect)).contains("proxy_pass http://$backend_host:8080;");
        assertThat(block.substring(notify, redirect)).doesNotContain("return 301");
        assertThat(block.substring(redirect)).contains("return 301 https://www.kizuhlab.club$request_uri;");
    }

    private static String read(String relative) throws Exception {
        Path cursor = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && cursor != null; i++) {
            Path candidate = cursor.resolve(relative);
            if (Files.exists(candidate)) {
                return Files.readString(candidate);
            }
            cursor = cursor.getParent();
        }
        throw new IllegalStateException("missing " + relative);
    }
}


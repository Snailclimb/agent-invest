package com.agentinvest.llm;

import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.llm.entity.LlmProviderConfigEntity;
import com.agentinvest.llm.form.LlmProviderConfigForm;
import com.agentinvest.llm.form.TestConnectionForm;
import com.agentinvest.llm.mapper.LlmProviderConfigMapper;
import com.agentinvest.security.OutboundUrlValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class LlmProviderConfigServiceTest {

    @Test
    void resolveApiKey_reusesStoredKeyWhenEditingAProvider() {
        LlmProviderConfigEntity entity = new LlmProviderConfigEntity();
        entity.setProviderId("custom-test");
        entity.setBaseUrl("https://api.example.com/v1");
        // SensitiveDataEncryptor intentionally accepts legacy plaintext values during migration.
        entity.setApiKeyEncrypted("stored-secret");

        LlmProviderConfigService service = service(mapperReturning(entity));
        TestConnectionForm form = new TestConnectionForm();
        form.setProviderId("custom-test");
        form.setBaseUrl("https://api.example.com/v1/");

        String apiKey = service.resolveApiKey(form);

        assertThat(apiKey).isEqualTo("stored-secret");
    }

    @Test
    void resolveApiKey_doesNotReuseStoredKeyForAChangedBaseUrl() {
        LlmProviderConfigEntity entity = new LlmProviderConfigEntity();
        entity.setProviderId("custom-test");
        entity.setBaseUrl("https://api.example.com/v1");
        entity.setApiKeyEncrypted("stored-secret");

        LlmProviderConfigService service = service(mapperReturning(entity));
        TestConnectionForm form = new TestConnectionForm();
        form.setProviderId("custom-test");
        form.setBaseUrl("https://attacker.example/v1");

        assertThat(service.resolveApiKey(form)).isNull();
    }

    @Test
    void upsertConfig_requiresAKeyWhenChangingTheBaseUrl() {
        LlmProviderConfigEntity entity = new LlmProviderConfigEntity();
        entity.setProviderId("custom-test");
        entity.setBaseUrl("https://api.example.com/v1");
        entity.setApiKeyEncrypted("stored-secret");
        OutboundUrlValidator outboundUrlValidator = mock(OutboundUrlValidator.class);
        LlmProviderConfigService service = service(mapperReturning(entity), outboundUrlValidator);
        LlmProviderConfigForm form = new LlmProviderConfigForm();
        form.setProviderName("Custom");
        form.setModelName("custom-model");
        form.setBaseUrl("https://other.example/v1");
        form.setActiveFlag(false);

        assertThatThrownBy(() -> service.upsertConfig("custom-test", form))
                .hasMessage("baseUrl 变更时必须重新填写 apiKey");
    }

    @Test
    void resolveApiKey_returnsNullForAnUnknownProvider() {
        LlmProviderConfigService service = service(mapperReturning(null));
        TestConnectionForm form = new TestConnectionForm();
        form.setProviderId("missing-provider");

        String apiKey = service.resolveApiKey(form);

        assertThat(apiKey).isNull();
    }

    @Test
    void resolveApiKey_prefersTheNewPlainKeyWithoutReadingStoredConfiguration() {
        LlmProviderConfigService service = service(mapperReturning(null));
        TestConnectionForm form = new TestConnectionForm();
        form.setProviderId("custom-test");
        form.setApiKey("new-secret");

        assertThat(service.resolveApiKey(form)).isEqualTo("new-secret");
    }

    private LlmProviderConfigService service(LlmProviderConfigMapper mapper) {
        return service(mapper, null);
    }

    private LlmProviderConfigService service(
            LlmProviderConfigMapper mapper, OutboundUrlValidator outboundUrlValidator) {
        LlmProviderConfigService service = new LlmProviderConfigService(
                new ObjectMapper(),
                new SensitiveDataEncryptor(),
                null,
                outboundUrlValidator,
                null,
                null);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        return service;
    }

    private LlmProviderConfigMapper mapperReturning(LlmProviderConfigEntity entity) {
        return (LlmProviderConfigMapper) Proxy.newProxyInstance(
                LlmProviderConfigMapper.class.getClassLoader(),
                new Class<?>[]{LlmProviderConfigMapper.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("selectOne")) {
                        return entity;
                    }
                    if (method.getName().equals("toString")) {
                        return "LlmProviderConfigMapperTestDouble";
                    }
                    return null;
                });
    }
}

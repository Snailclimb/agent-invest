package com.agentinvest.agent.infrastructure.agentscope;

import io.agentscope.core.state.State;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.extensions.redis.state.RedisAgentStateStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用 Testcontainers Redis 验证生产链路 {@link RedisAgentStateStore} 的真实读写与序列化行为。
 *
 * <p>背景：生产 {@code AgentScopeStateStoreConfig} 默认装配 {@link RedisAgentStateStore}，
 * 但既有测试 {@code BaseAgentCoreLogicTest} 只把 {@code InMemoryAgentStateStore} 当作 BaseAgent
 * 的构造参数，从未验证 Redis 实现在真实 Redis 下的 save/get/getList/exists/delete/listSessionIds
 * 契约，也没覆盖其 JSON 序列化（{@code JsonCodec}）往返。这是生产核心链路的测试空白。
 *
 * <p>本测试起一个一次性 Redis 容器，覆盖：
 * <ul>
 *   <li>单条 / 列表 State 的 JSON 序列化往返；</li>
 *   <li>exists / delete / listSessionIds；</li>
 *   <li>keyPrefix 与 namespace 两个维度的隔离。</li>
 * </ul>
 *
 * <p>不涉及 ReActAgent 的 pending tool recovery（那需要真实跑 Agent + LLM，见第二层评估）。
 */
@Testcontainers
class RedisAgentStateStoreIntegrationTest {

    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7-alpine");
    private static final String NS = "agentinvest:test";
    private static final String KEY_PREFIX = "agentinvest:test:state:";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(REDIS_IMAGE).withExposedPorts(6379);

    private static RedisClient redisClient;
    private static RedisAgentStateStore store;

    @BeforeAll
    static void startStore() {
        RedisURI uri = RedisURI.builder()
                .withHost(REDIS.getHost())
                .withPort(REDIS.getMappedPort(6379))
                .build();
        redisClient = RedisClient.create(uri);
        store = RedisAgentStateStore.builder()
                .lettuceClient(redisClient)
                .keyPrefix(KEY_PREFIX)
                .build();
    }

    @AfterAll
    static void stopStore() {
        if (store != null) {
            store.close();
        }
        if (redisClient != null) {
            redisClient.shutdown();
        }
    }

    @Test
    void saveAndGetRoundTripsSingleState() {
        TestState original = new TestState("researcher-summary", 3);

        store.save(NS, "session-rt-single", "state-1", original);

        Optional<TestState> loaded = store.get(NS, "session-rt-single", "state-1", TestState.class);
        assertThat(loaded).isPresent();
        assertThat(loaded.get()).isEqualTo(original);
    }

    @Test
    void versionedSaveRejectsStaleWriterWithoutLosingLatestState() {
        String session = "session-version-conflict";
        assertThat(store.supportsVersioning()).isTrue();
        var absent = store.getVersioned(NS, session, "state-1", TestState.class);
        assertThat(absent.isPresent()).isFalse();
        assertThat(absent.version()).isZero();
        long initialVersion = store.saveIfVersion(NS, session, "state-1",
                new TestState("initial", 1), absent.version());
        var staleReader = store.getVersioned(NS, session, "state-1", TestState.class);
        TestState latest = new TestState("latest", 2);
        long latestVersion = store.saveIfVersion(NS, session, "state-1", latest, initialVersion);

        long rejected = store.saveIfVersion(NS, session, "state-1",
                new TestState("stale", 3), staleReader.version());

        assertThat(rejected).isEqualTo(AgentStateStore.UNVERSIONED);
        var preserved = store.getVersioned(NS, session, "state-1", TestState.class);
        assertThat(preserved.value()).isEqualTo(latest);
        assertThat(preserved.version()).isEqualTo(latestVersion).isGreaterThan(initialVersion);
    }

    @Test
    void getReturnsEmptyForMissingState() {
        Optional<TestState> loaded = store.get(NS, "session-missing", "state-x", TestState.class);
        assertThat(loaded).isEmpty();
    }

    @Test
    void saveListAndGetListRoundTripsMultipleStates() {
        List<TestState> states = List.of(
                new TestState("a", 1),
                new TestState("b", 2),
                new TestState("c", 3));

        store.save(NS, "session-rt-list", "list-1", states);

        List<TestState> loaded = store.getList(NS, "session-rt-list", "list-1", TestState.class);
        assertThat(loaded).containsExactlyElementsOf(states);
    }

    @Test
    void existsReflectsSaveAndDelete() {
        store.save(NS, "session-exists", "state-1", new TestState("x", 1));

        assertThat(store.exists(NS, "session-exists")).isTrue();

        store.delete(NS, "session-exists");

        assertThat(store.exists(NS, "session-exists")).isFalse();
        assertThat(store.get(NS, "session-exists", "state-1", TestState.class)).isEmpty();
    }

    /**
     * RedisAgentStateStore 未重写 {@code AgentStateStore} 的三参
     * {@code delete(namespace, sessionId, stateId)}——后者在 2.0.1 接口里仍是 no-op
     * （默认实现只有 {@code return}）。钉住这一事实：项目若需要删单个 state，不能用三参 delete，
     * 只能删整个 session（双参 delete）或覆盖写入。AgentScope 未来若重写该方法，此测试会失败提示重新评估。
     */
    @Test
    void threeArgDeleteIsCurrentlyNoOp() {
        store.save(NS, "session-noop", "state-1", new TestState("keep", 1));

        store.delete(NS, "session-noop", "state-1");

        assertThat(store.get(NS, "session-noop", "state-1", TestState.class))
                .as("三参 delete 在 RedisAgentStateStore 上是继承的 no-op，不会真正删除")
                .isPresent();
    }

    @Test
    void listSessionIdsReturnsSavedSessions() {
        store.save(NS, "session-list-a", "s", new TestState("a", 1));
        store.save(NS, "session-list-b", "s", new TestState("b", 2));

        Set<String> sessions = store.listSessionIds(NS);

        assertThat(sessions).contains("session-list-a", "session-list-b");
    }

    @Test
    void keyPrefixIsolatesStores() {
        // 同一个 Redis、同一个 namespace/session/stateId，但不同 keyPrefix → 数据互不可见。
        // 注意：otherStore 必须用独立的 RedisClient。RedisAgentStateStore.close() 会关闭其
        // lettuceClient 的底层资源（含 Lettuce 的 HashedWheelTimer），若复用主 redisClient，
        // otherStore.close() 会把主 store 也一并搞停（"cannot be started once stopped"）。
        RedisURI otherUri = RedisURI.builder()
                .withHost(REDIS.getHost())
                .withPort(REDIS.getMappedPort(6379))
                .build();
        RedisClient otherClient = RedisClient.create(otherUri);
        try {
            RedisAgentStateStore otherStore = RedisAgentStateStore.builder()
                    .lettuceClient(otherClient)
                    .keyPrefix("agentinvest:other:state:")
                    .build();
            try {
                store.save(NS, "session-prefix", "state-1", new TestState("from-default", 1));
                otherStore.save(NS, "session-prefix", "state-1", new TestState("from-other", 2));

                TestState fromDefault = store.get(NS, "session-prefix", "state-1", TestState.class).orElseThrow();
                TestState fromOther = otherStore.get(NS, "session-prefix", "state-1", TestState.class).orElseThrow();

                assertThat(fromDefault.getPayload()).isEqualTo("from-default");
                assertThat(fromOther.getPayload()).isEqualTo("from-other");
            } finally {
                otherStore.close();
            }
        } finally {
            otherClient.shutdown();
        }
    }

    @Test
    void differentNamespacesAreIsolated() {
        store.save("ns-1", "session-ns", "state-1", new TestState("in-ns-1", 1));
        store.save("ns-2", "session-ns", "state-1", new TestState("in-ns-2", 2));

        TestState fromNs1 = store.get("ns-1", "session-ns", "state-1", TestState.class).orElseThrow();
        TestState fromNs2 = store.get("ns-2", "session-ns", "state-1", TestState.class).orElseThrow();

        assertThat(fromNs1.getPayload()).isEqualTo("in-ns-1");
        assertThat(fromNs2.getPayload()).isEqualTo("in-ns-2");
    }

    /**
     * 最小可序列化 State：默认构造 + getter/setter，Jackson 默认序列化器即可往返。
     * 这里不用真实的 AgentState（字段多、构造繁琐），因为本测试目标是验证
     * RedisAgentStateStore 的存储契约，store 对 State 具体类型透明（统一走 JsonCodec）。
     */
    public static class TestState implements State {
        private String payload;
        private int seq;

        public TestState() {
        }

        public TestState(String payload, int seq) {
            this.payload = payload;
            this.seq = seq;
        }

        public String getPayload() {
            return payload;
        }

        public void setPayload(String payload) {
            this.payload = payload;
        }

        public int getSeq() {
            return seq;
        }

        public void setSeq(int seq) {
            this.seq = seq;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TestState)) return false;
            TestState that = (TestState) o;
            return seq == that.seq && Objects.equals(payload, that.payload);
        }

        @Override
        public int hashCode() {
            return Objects.hash(payload, seq);
        }
    }
}

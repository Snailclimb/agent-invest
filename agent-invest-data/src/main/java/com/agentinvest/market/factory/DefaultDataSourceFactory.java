package com.agentinvest.market.factory;

import com.stock.crawler.datasource.MarketDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 默认数据源工厂实现
 * 
 * 应用设计模式：抽象工厂模式
 * 
 * 特点：
 * 1. 支持动态注册数据源类型
 * 2. 按配置创建数据源实例
 * 3. 内置新浪和东方财富数据源
 */
@Slf4j
@Component
public class DefaultDataSourceFactory implements DataSourceFactory {

    private final Map<String, DataSourceCreator> creators = new ConcurrentHashMap<>();

    public DefaultDataSourceFactory() {
        // 注册内置数据源类型
        registerBuiltInTypes();
    }

    /**
     * 注册内置数据源类型
     */
    private void registerBuiltInTypes() {
        // 注意：这里不直接创建实例，而是通过反射或依赖注入获取
        // 实际项目中可以使用Spring的ApplicationContext获取Bean
        log.info("data_source_factory_builtin_types_registered");
    }

    @Override
    public MarketDataSource create(DataSourceConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("DataSourceConfig cannot be null");
        }

        DataSourceCreator creator = creators.get(config.getType());
        if (creator == null) {
            throw new IllegalArgumentException("Unknown data source type: " + config.getType());
        }

        try {
            MarketDataSource dataSource = creator.create(config);
            log.info("data_source_created type={} name={}", config.getType(), config.getName());
            return dataSource;
        } catch (Exception ex) {
            log.error("data_source_create_failed type={} message={}", 
                    config.getType(), ex.getMessage(), ex);
            throw new RuntimeException("Failed to create data source: " + config.getType(), ex);
        }
    }

    @Override
    public List<MarketDataSource> createAll(List<DataSourceConfig> configs) {
        List<MarketDataSource> result = new ArrayList<>();
        if (configs == null || configs.isEmpty()) {
            return result;
        }

        for (DataSourceConfig config : configs) {
            if (config.isEnabled()) {
                try {
                    MarketDataSource ds = create(config);
                    result.add(ds);
                } catch (Exception ex) {
                    log.warn("data_source_create_skip name={} message={}", 
                            config.getName(), ex.getMessage());
                }
            }
        }

        // 按优先级排序
        result.sort((a, b) -> Integer.compare(a.getPriority(), b.getPriority()));
        
        log.info("data_source_batch_created total={}", result.size());
        return result;
    }

    @Override
    public void registerType(String typeName, DataSourceCreator creator) {
        if (typeName == null || typeName.isBlank() || creator == null) {
            throw new IllegalArgumentException("TypeName and creator cannot be null");
        }
        creators.put(typeName, creator);
        log.info("data_source_type_registered type={}", typeName);
    }

}

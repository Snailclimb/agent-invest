package com.agentinvest.market.factory;

import com.stock.crawler.datasource.MarketDataSource;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * 数据源工厂接口
 * 
 * 应用设计模式：抽象工厂模式
 * 
 * 优势：
 * 1. 支持动态添加数据源
 * 2. 统一创建数据源实例
 * 3. 隔离数据源创建细节
 */
public interface DataSourceFactory {

    /**
     * 创建数据源
     *
     * @param config 数据源配置
     * @return 数据源实例
     */
    MarketDataSource create(DataSourceConfig config);

    /**
     * 批量创建数据源
     *
     * @param configs 数据源配置列表
     * @return 数据源实例列表
     */
    List<MarketDataSource> createAll(List<DataSourceConfig> configs);

    /**
     * 注册数据源类型
     *
     * @param typeName 类型名称
     * @param creator  创建器
     */
    void registerType(String typeName, DataSourceCreator creator);

    /**
     * 数据源创建器
     */
    @FunctionalInterface
    interface DataSourceCreator {
        MarketDataSource create(DataSourceConfig config);
    }

    /**
     * 数据源配置
     */
    @Getter
    @Builder
    class DataSourceConfig {
        /**
         * 数据源类型
         */
        private final String type;

        /**
         * 数据源名称
         */
        private final String name;

        /**
         * 优先级（数字越小优先级越高）
         */
        @Builder.Default
        private final int priority = 100;

        /**
         * 是否启用
         */
        @Builder.Default
        private final boolean enabled = true;

        /**
         * 扩展配置（JSON格式）
         */
        private final String extendedConfig;
    }
}

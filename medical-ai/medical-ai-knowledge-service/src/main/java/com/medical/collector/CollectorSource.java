package com.medical.collector;

import com.medical.config.MedicalCollectorProperties;

import java.util.List;

/**
 * 可插拔数据源：按配置类型（catalog / inbox / http）采集一批待入库的医疗知识条目。
 *
 * <p>数据源只负责「取数 + 归一化」，去重、入库、切片、审核发布、向量化与 ES 同步统一由
 * {@link CollectorService}/{@link CollectorIngestService} 处理。</p>
 */
public interface CollectorSource {

    /** 数据源类型标识，与 medical.collector.sources[].type 对应 */
    String type();

    /**
     * 采集一批条目。
     *
     * @param config 该数据源配置
     * @param props  全局采集配置（超时、免责声明等）
     */
    List<CollectedItem> collect(MedicalCollectorProperties.SourceConfig config, MedicalCollectorProperties props) throws Exception;
}

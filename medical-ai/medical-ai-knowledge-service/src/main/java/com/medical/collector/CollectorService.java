package com.medical.collector;

import com.medical.vo.CollectorRunResultVO;
import com.medical.vo.CollectorStatusVO;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 医疗数据采集编排：按配置的数据源采集 → 逐条入库（去重/切片/标签/自动发布）→ 触发向量化回填 → ES 同步。
 *
 * <p>后台定时（{@link CollectorScheduler}，cron 默认每小时整点）与管理接口
 * {@code POST /api/v1/knowledge/collector/run} 共用同一个 {@link #run(String, Integer)}；
 * 同一时刻只允许一个采集任务执行（{@link AtomicBoolean} 互斥，冲突返回 400 业务错误）。
 * 单条入库失败只计入 failed，不中断同批其他条目；单个数据源失败记为源级 error，不中断其他数据源。</p>
 */
public interface CollectorService {

    CollectorRunResultVO run(String sourceName, Integer limit);

    CollectorRunResultVO run(String sourceName, Integer limit, Boolean autoPublishOverride);

    void scheduledRun();

    CollectorStatusVO status();

}

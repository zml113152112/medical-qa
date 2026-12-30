package com.medical.service;

import com.medical.common.PageResult;
import com.medical.bo.UserStatusBo;
import com.medical.vo.MiniUserVO;

/**
 * 管理端小程序用户管理：分页查询、详情、启停、删除。
 *
 * <p>停用或删除用户时批量吊销其 Redis 中的 C 端令牌（{@code medical:mini:token:*}，
 * 令牌索引存于 {@code medical:mini:user_tokens:<userId>} 集合）；C 端每次请求也会校验用户状态，
 * 双保险确保停用立即生效。不返回/修改任何微信凭据，也不保存 session_key。</p>
 */
public interface MiniUserAdminService {

    PageResult<MiniUserVO> page(int pageNum, int pageSize, String keyword, String status, String platform);

    MiniUserVO detail(Long id);

    MiniUserVO updateStatus(Long id, UserStatusBo request);

    boolean delete(Long id);

}

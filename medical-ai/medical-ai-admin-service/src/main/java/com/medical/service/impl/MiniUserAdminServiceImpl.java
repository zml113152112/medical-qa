package com.medical.service.impl;

import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.bo.UserStatusBo;
import com.medical.entity.MiniUser;
import com.medical.mapper.MiniUserMapper;
import com.medical.security.MiniTokenConstants;
import com.medical.vo.MiniUserVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.medical.service.MiniUserAdminService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 管理端小程序用户管理：分页查询、详情、启停、删除。
 *
 * <p>停用或删除用户时批量吊销其 Redis 中的 C 端令牌（{@code medical:mini:token:*}，
 * 令牌索引存于 {@code medical:mini:user_tokens:<userId>} 集合）；C 端每次请求也会校验用户状态，
 * 双保险确保停用立即生效。不返回/修改任何微信凭据，也不保存 session_key。</p>
 */
@Service
@Slf4j
public class MiniUserAdminServiceImpl implements MiniUserAdminService {


    @Resource
    public MiniUserMapper miniUserMapper;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;

    public PageResult<MiniUserVO> page(int pageNum, int pageSize, String keyword, String status, String platform) {
        int current = Math.max(1, pageNum);
        int size = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<MiniUser> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(MiniUser::getNickname, kw)
                    .or().like(MiniUser::getOpenid, kw)
                    .or().like(MiniUser::getPhone, kw));
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(MiniUser::getStatus, status.trim().toUpperCase());
        }
        if (platform != null && !platform.isBlank()) {
            wrapper.eq(MiniUser::getPlatform, platform.trim().toLowerCase());
        }
        wrapper.orderByDesc(MiniUser::getCreateTime).orderByDesc(MiniUser::getId);
        Page<MiniUser> page = miniUserMapper.selectPage(new Page<>(current, size), wrapper);
        List<MiniUserVO> records = new ArrayList<>();
        for (MiniUser user : page.getRecords()) {
            records.add(toVO(user));
        }
        return PageResult.of(records, page.getTotal(), current, size);
    }

    public MiniUserVO detail(Long id) {
        return toVO(requireUser(id));
    }

    /** 启用/停用小程序用户；停用立即吊销其所有 C 端令牌 */
    @Transactional(rollbackFor = Exception.class)
    public MiniUserVO updateStatus(Long id, UserStatusBo request) {
        String status = request == null || request.getStatus() == null ? "" : request.getStatus().trim().toUpperCase();
        if (!EnableStatusEnum.isValid(status)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "状态仅支持 ENABLED / DISABLED");
        }
        MiniUser user = requireUser(id);
        user.setStatus(status);
        user.setUpdateTime(LocalDateTime.now());
        miniUserMapper.updateById(user);
        if (EnableStatusEnum.isDisabled(status)) {
            revokeTokens(id);
            log.info("管理端停用小程序用户: id={} openid={}", id, maskOpenid(user.getOpenid()));
        }
        return toVO(user);
    }

    /** 删除小程序用户并吊销其所有 C 端令牌 */
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Long id) {
        MiniUser user = requireUser(id);
        revokeTokens(id);
        miniUserMapper.deleteById(id);
        log.info("管理端删除小程序用户: id={} openid={}", id, maskOpenid(user.getOpenid()));
        return true;
    }

    private MiniUser requireUser(Long id) {
        MiniUser user = id == null ? null : miniUserMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ResultCode.MINI_USER_NOT_FOUND);
        }
        return user;
    }

    /** 吊销指定用户全部 C 端令牌（Redis 不可用时仅记录日志；C 端请求时会再按用户状态拦截） */
    private void revokeTokens(Long userId) {
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis == null) {
                return;
            }
            String setKey = MiniTokenConstants.USER_TOKENS_KEY_PREFIX + userId;
            Set<String> tokens = redis.opsForSet().members(setKey);
            if (tokens != null && !tokens.isEmpty()) {
                for (String token : tokens) {
                    redis.delete(MiniTokenConstants.TOKEN_KEY_PREFIX + token);
                }
            }
            redis.delete(setKey);
        } catch (Exception e) {
            log.warn("吊销小程序用户令牌失败: userId={}, {}", userId, e.getMessage());
        }
    }

    private MiniUserVO toVO(MiniUser user) {
        MiniUserVO vo = new MiniUserVO();
        vo.setId(user.getId() == null ? null : String.valueOf(user.getId()));
        vo.setOpenid(user.getOpenid());
        vo.setUnionid(user.getUnionid());
        vo.setNickname(user.getNickname());
        vo.setAvatarUrl(user.getAvatarUrl());
        vo.setGender(user.getGender());
        vo.setProvince(user.getProvince());
        vo.setCity(user.getCity());
        vo.setPhone(user.getPhone());
        vo.setPlatform(user.getPlatform());
        vo.setStatus(user.getStatus());
        vo.setLoginCount(user.getLoginCount());
        vo.setLastLoginTime(TimeUtil.format(user.getLastLoginTime()));
        vo.setCreateTime(TimeUtil.format(user.getCreateTime()));
        vo.setUpdateTime(TimeUtil.format(user.getUpdateTime()));
        return vo;
    }

    private String maskOpenid(String openid) {
        if (openid == null || openid.length() <= 8) {
            return "***";
        }
        return openid.substring(0, 4) + "***" + openid.substring(openid.length() - 4);
    }
}

package com.medical.vo;

import java.util.List;
import lombok.Data;

/** GET /api/v1/auth/current 响应 */
@Data
public class CurrentUserVO {

    private String id;
    private String username;
    private String nickname;
    private String roleCode;
    private String roleName;
    private List<String> permissions;
}

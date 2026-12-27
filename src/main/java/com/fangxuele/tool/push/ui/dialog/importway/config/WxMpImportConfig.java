package com.fangxuele.tool.push.ui.dialog.importway.config;

import lombok.Data;

@Data
public class WxMpImportConfig {

    /**
     * 1:全部，2：标签取并集，3:标签取交集
     */
    private Integer userType;

    /**
     * 标签id
     */
    private Long tagId;
    private boolean importBasicInfo;
    private boolean importAvatar;
    public static WxMpImportConfig fromReplayMetadata(String json){
        var metadata=cn.hutool.json.JSONUtil.parseObj(json);
        if(!metadata.containsKey("importBasicInfo")||!metadata.containsKey("importAvatar")||
                !(metadata.get("importBasicInfo") instanceof Boolean)||!(metadata.get("importAvatar") instanceof Boolean))
            throw new IllegalStateException("旧版公众号人群未保存变量选项，请重新导入并替换后再自动刷新");
        WxMpImportConfig config=cn.hutool.json.JSONUtil.toBean(json,WxMpImportConfig.class);
        if(config==null||config.userType==null||config.userType<1||config.userType>2||
            (config.userType==2&&config.tagId==null))
            throw new IllegalStateException("公众号刷新来源无效或包含手工交集，请重新完整导入");
        return config;
    }
}

package com.fangxuele.tool.push.util;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.CharsetUtil;
import cn.hutool.setting.Setting;

import java.io.File;
import java.nio.file.*;
import com.fangxuele.tool.push.maintenance.ClassicCredentials;

/**
 * <pre>
 * 配置管理基类
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/14.
 */
public class ConfigBaseUtil {
    /**
     * 设置文件路径
     */
    private String settingFilePath = SystemUtil.CONFIG_HOME + "config" + File.separator + "config.setting";

    Setting setting;

    ConfigBaseUtil() {
        setting = new Setting(FileUtil.touch(settingFilePath), CharsetUtil.CHARSET_UTF_8, false);
    }

    public void setProps(String key, String value) {
        setting.put(key, value);
    }

    public String getProps(String key) {
        return setting.get(key);
    }

    protected String getProtected(String key, String group) {
        return ClassicCredentials.local().reveal(setting.getStr(key, group, ""));
    }

    protected void setProtected(String key, String group, String value) {
        setting.putByGroup(key, group, ClassicCredentials.local().protect(value));
    }

    /** Upgrade the legacy settings only after successful schema validation.
     * Validate all existing ciphertext before creating a key or persisting changes. */
    public synchronized void validateCredentials() {
        String[][] fields = {{"mailPassword","setting.mail"},{"password","setting.mysql"},{"url","setting.mysql"}};
        ClassicCredentials credentials = ClassicCredentials.local();
        for (String[] field:fields) credentials.reveal(setting.getStr(field[0],field[1],""));
    }

    public synchronized void migrateCredentials() {
        String[][] fields = {{"mailPassword","setting.mail"},{"password","setting.mysql"},{"url","setting.mysql"}};
        ClassicCredentials credentials = ClassicCredentials.local();
        validateCredentials();
        boolean changed=false;
        for (String[] field:fields) {
            String value=setting.getStr(field[0],field[1],"");
            if (!value.isEmpty() && !value.startsWith(ClassicCredentials.PREFIX)) {
                setting.putByGroup(field[0],field[1],credentials.protect(value)); changed=true;
            }
        }
        if(changed) save();
    }

    /** Store via a private same-filesystem temporary file. Never write decrypted credentials. */
    public synchronized void save() {
        Path destination=Path.of(settingFilePath);
        Path temp=null;
        try {
            temp=Files.createTempFile(destination.getParent(), ".config-", ".tmp");
            ClassicCredentials.restrict(temp,false);
            setting.store(temp.toString());
            ClassicCredentials.restrict(temp,false);
            Files.move(temp,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } catch(Exception e) {
            throw new IllegalStateException("配置未保存：无法安全写入本地配置目录");
        } finally {if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}

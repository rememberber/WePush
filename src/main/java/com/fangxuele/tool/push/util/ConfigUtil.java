package com.fangxuele.tool.push.util;

/**
 * <pre>
 * 配置管理
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/14.
 */
public class ConfigUtil extends ConfigBaseUtil {

    private static final boolean DEFAULT_AUTO_CHECK_UPDATE = true;
    private static final boolean DEFAULT_AUTO_DOWNLOAD_UPDATE = true;
    private static ConfigUtil configUtil = new ConfigUtil();

    public static ConfigUtil getInstance() {
        return configUtil;
    }

    private ConfigUtil() {
        super();
    }

    public int getMsgType() {
        return setting.getInt("msgType", "msg", 13);
    }

    public void setMsgType(int msgType) {
        setting.putByGroup("msgType", "msg", String.valueOf(msgType));
    }

    public String getMsgName() {
        return setting.getStr("msgName", "msg", "");
    }

    public void setMsgName(String msgName) {
        setting.putByGroup("msgName", "msg", msgName);
    }

    public String getMemberSql() {
        return setting.getStr("sql", "member", "");
    }

    public void setMemberSql(String memberSql) {
        setting.putByGroup("sql", "member", memberSql);
    }

    public boolean isDryRun() {
        return setting.getBool("dryRun", "push", true);
    }

    public void setDryRun(boolean dryRun) {
        setting.putByGroup("dryRun", "push", String.valueOf(dryRun));
    }

    public boolean isAutoCheckUpdate() {
        return setting.getBool("autoCheckUpdate", "setting.normal", DEFAULT_AUTO_CHECK_UPDATE);
    }

    public boolean isAiIntegrationEnabled() {
        return setting.getBool("enabled", "ai.integration", false);
    }

    public void setAiIntegrationEnabled(boolean enabled) {
        setting.putByGroup("enabled", "ai.integration", String.valueOf(enabled));
    }

    public void setAutoCheckUpdate(boolean autoCheckUpdate) {
        setting.putByGroup("autoCheckUpdate", "setting.normal", String.valueOf(autoCheckUpdate));
    }

    public boolean isAutoDownloadUpdate() {
        return setting.getBool("autoDownloadUpdate", "setting.normal", DEFAULT_AUTO_DOWNLOAD_UPDATE);
    }

    public void setAutoDownloadUpdate(boolean autoDownloadUpdate) {
        setting.putByGroup("autoDownloadUpdate", "setting.normal", String.valueOf(autoDownloadUpdate));
    }

    public boolean isUseTray() {
        return setting.getBool("useTray", "setting.normal", true);
    }

    public void setUseTray(boolean useTray) {
        setting.putByGroup("useTray", "setting.normal", String.valueOf(useTray));
    }

    public boolean isCloseToTray() {
        return setting.getBool("closeToTray", "setting.normal", true);
    }

    public void setCloseToTray(boolean closeToTray) {
        setting.putByGroup("closeToTray", "setting.normal", String.valueOf(closeToTray));
    }

    public boolean isDefaultMaxWindow() {
        return setting.getBool("defaultMaxWindow", "setting.normal", true);
    }

    public void setDefaultMaxWindow(boolean defaultMaxWindow) {
        setting.putByGroup("defaultMaxWindow", "setting.normal", String.valueOf(defaultMaxWindow));
    }

    public boolean isUnifiedBackground() {
        return setting.getBool("unifiedBackground", "setting.normal", true);
    }

    public void setUnifiedBackground(boolean unifiedBackground) {
        setting.putByGroup("unifiedBackground", "setting.normal", String.valueOf(unifiedBackground));
    }

    public Integer getMaxThreads() {
        return setting.getInt("maxThreads", "setting.normal", 100);
    }

    public void setMaxThreads(Integer maxThreads) {
        setting.putByGroup("maxThreads", "setting.normal", String.valueOf(maxThreads));
    }

    public long getPushTotal() {
        return setting.getLong("pushTotal", "setting.normal", 0L);
    }

    public void setPushTotal(long pushTotal) {
        setting.putByGroup("pushTotal", "setting.normal", String.valueOf(pushTotal));
    }

    public String getBeforeVersion() {
        return setting.getStr("beforeVersion", "setting.normal", "v_0.0.0");
    }

    public void setBeforeVersion(String beforeVersion) {
        setting.putByGroup("beforeVersion", "setting.normal", beforeVersion);
    }

    public String getMailHost() {
        return setting.getStr("mailHost", "setting.mail", "smtp.163.com");
    }

    public void setMailHost(String mailHost) {
        setting.putByGroup("mailHost", "setting.mail", mailHost);
    }

    public String getMailPort() {
        return setting.getStr("mailPort", "setting.mail", "25");
    }

    public void setMailPort(String mailPort) {
        setting.putByGroup("mailPort", "setting.mail", mailPort);
    }

    public String getMailFrom() {
        return setting.getStr("mailFrom", "setting.mail", "");
    }

    public void setMailFrom(String mailFrom) {
        setting.putByGroup("mailFrom", "setting.mail", mailFrom);
    }

    public String getMailUser() {
        return setting.getStr("mailUser", "setting.mail", "");
    }

    public void setMailUser(String mailUser) {
        setting.putByGroup("mailUser", "setting.mail", mailUser);
    }

    public String getMailPassword() {
        return getProtected("mailPassword", "setting.mail");
    }

    public void setMailPassword(String mailPassword) {
        setProtected("mailPassword", "setting.mail", mailPassword);
    }

    public boolean isMailUseStartTLS() {
        return setting.getBool("mailUseStartTLS", "setting.mail", false);
    }

    public void setMailUseStartTLS(boolean mailUseStartTLS) {
        setting.putByGroup("mailUseStartTLS", "setting.mail", String.valueOf(mailUseStartTLS));
    }

    public boolean isMailUseSSL() {
        return setting.getBool("mailUseSSL", "setting.mail", false);
    }

    public void setMailUseSSL(boolean mailUseSSL) {
        setting.putByGroup("mailUseSSL", "setting.mail", String.valueOf(mailUseSSL));
    }

    /** Existing configured integrations retain legacy behavior until the owner chooses verified TLS. */
    public boolean isDbTlsVerified() {
        String choice=setting.getStr("tlsMode","setting.mysql","");
        if ("VERIFY".equals(choice)) return true;
        if ("LEGACY".equals(choice)) return false;
        String url=getMysqlUrl();
        return url==null || url.isBlank();
    }

    public void setDbTlsVerified(boolean verified) {
        setting.putByGroup("tlsMode","setting.mysql",verified?"VERIFY":"LEGACY");
    }

    public String getDbType() {
        return setting.getStr("dbType", "setting.mysql", "MySQL");
    }

    public void setDbType(String dbType) {
        setting.putByGroup("dbType", "setting.mysql", dbType);
    }

    public String getMysqlUrl() {
        return getProtected("url", "setting.mysql");
    }

    public void setMysqlUrl(String mysqlUrl) {
        setProtected("url", "setting.mysql", mysqlUrl);
    }

    public String getMysqlUser() {
        return setting.getStr("user", "setting.mysql", "");
    }

    public void setMysqlUser(String mysqlUser) {
        setting.putByGroup("user", "setting.mysql", mysqlUser);
    }

    public String getMysqlPassword() {
        return getProtected("password", "setting.mysql");
    }

    public void setMysqlPassword(String mysqlPassword) {
        setProtected("password", "setting.mysql", mysqlPassword);
    }

    public String getTheme() {
        return setting.getStr("theme", "setting.appearance", "Flat macOS Dark");
    }

    public void setTheme(String theme) {
        setting.putByGroup("theme", "setting.appearance", theme);
    }

    public String getFont() {
        if (SystemUtil.isLinuxOs()) {
            return setting.getStr("font", "setting.appearance", "Noto Sans CJK HK");
        } else if (SystemUtil.isMacOs()) {
            return setting.getStr("font", "setting.appearance", "PingFang SC");
        } else {
            return setting.getStr("font", "setting.appearance", "微软雅黑");
        }
    }

    public void setFont(String font) {
        setting.putByGroup("font", "setting.appearance", font);
    }

    public int getFontSize() {
        return setting.getInt("fontSize", "setting.appearance", 12);
    }

    public void setFontSize(int fontSize) {
        setting.putByGroup("fontSize", "setting.appearance", String.valueOf(fontSize));
    }

}

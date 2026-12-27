package com.fangxuele.tool.push.update;

import javax.swing.JOptionPane;

/** Acquire the profile lock before App class initialization opens the SQLite/config files. */
public final class ClassicBootstrap {
    private ClassicBootstrap() {}
    public static void main(String[] args) {
        try {
            String stageValue = System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE");
            if (stageValue != null) {
                var stage=java.nio.file.Path.of(stageValue);
                var expected=java.nio.file.Path.of(System.getProperty("user.home")).toRealPath().resolve(".WePush5");
                if(!ClassicUpdateFiles.validStage(stage)||!expected.toString().equals(ClassicUpdateFiles.readPlan(stage).getProperty("profile")))
                    throw new java.io.IOException("Update profile identity mismatch before database initialization");
            }
            if (!ClassicUpdateFiles.acquireInstance()) {
                if(stageValue!=null){System.err.println("Classic update profile already occupied");System.exit(1);return;}
                JOptionPane.showMessageDialog(null,"WePush Classic 已在运行，请先退出另一个 Classic 实例。","WePush Classic",JOptionPane.INFORMATION_MESSAGE);
                return;
            }
        } catch(Exception e) {
            if(System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE")!=null){System.err.println("Classic startup update lock unavailable: "+e);System.exit(1);return;}
            // A linked/custom legacy profile need not prevent normal use. Automatic replacement remains unavailable.
            System.err.println("Classic profile lock unavailable; automatic update is disabled: "+e);
        }
        if(System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE")==null){
            try {
                var notice=ClassicUpdateFiles.startupNotice(ClassicUpdateTrust.version(com.fangxuele.tool.push.ui.UiConsts.APP_VERSION));
                if(notice!=null){
                    String message=notice.recoveryRequired()?"上次更新未就绪且新版本启动过程中数据库或配置已变更。为保护数据，旧版暂不打开该数据目录。请重新安装对应新版，或在关闭应用后从备份恢复。\n备份："+notice.stage().resolve("profile-backup"):
                            "上一轮重启更新未完成，已恢复原应用；原业务数据未被覆盖。可稍后重试。\n更新记录："+notice.stage().resolve("update.log");
                    JOptionPane.showMessageDialog(null,message,"Classic 更新恢复",JOptionPane.WARNING_MESSAGE);
                    if(notice.recoveryRequired())return;ClassicUpdateFiles.acknowledgeFailure(notice);
                }
            }catch(ClassicUpdateFiles.RecoveryNoticeException e){
                JOptionPane.showMessageDialog(null,"更新恢复记录无法验证。为保护数据，请先按恢复说明保留并核对备份，或重新安装对应新版。","Classic 更新恢复",JOptionPane.ERROR_MESSAGE);return;
            }catch(Exception e){System.err.println("Cannot read prior Classic update status: "+e);}
        }
        if(System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE")==null && ClassicUpdateFiles.hasInstanceLock()) {
            try {
                com.fangxuele.tool.push.maintenance.ClassicMaintenance.applyPendingRestore(ClassicUpdateFiles.profile());
            } catch(Exception error) {
                JOptionPane.showMessageDialog(null, "恢复未完成，Classic 未打开业务数据库。\n请保留维护目录中的待恢复和原数据备份后重试。", "Classic 数据恢复", JOptionPane.ERROR_MESSAGE);
                return;
            }
        }
        if(System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE")!=null){
            try{ClassicUpdateFiles.markBooting(ClassicUpdateTrust.version(com.fangxuele.tool.push.ui.UiConsts.APP_VERSION),
                    java.nio.file.Path.of(ClassicBootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI()),java.nio.file.Path.of(System.getProperty("java.home")));}
            catch(Exception error){System.err.println("Classic boot identity not acknowledged: "+error);System.exit(1);return;}
        }
        com.fangxuele.tool.push.App.main(args);
    }
}

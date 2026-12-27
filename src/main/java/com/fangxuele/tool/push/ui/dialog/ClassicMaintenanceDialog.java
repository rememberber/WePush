package com.fangxuele.tool.push.ui.dialog;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.maintenance.ClassicMaintenance;
import com.fangxuele.tool.push.update.ClassicUpdateFiles;
import com.fangxuele.tool.push.update.ClassicUpdateGuard;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;

/** Local-only maintenance actions with explicit confirmation and no live restore. */
public final class ClassicMaintenanceDialog extends JDialog {
    private final JTextArea status=new JTextArea(11,58);
    private final JButton backup=new JButton("创建加密备份"),restore=new JButton("恢复 / 迁移备份"),cancel=new JButton("取消待恢复");
    private final JButton migration=new JButton("导出旧版/Next 迁移副本");
    private final JButton diagnostic=new JButton("本地诊断"),masked=new JButton("脱敏配置"),copy=new JButton("复制报告"),clean=new JButton("清理旧运行日志");
    private final List<JButton> actions=List.of(backup,restore,cancel,migration,diagnostic,masked,copy,clean);
    private boolean copyAllowed;

    public ClassicMaintenanceDialog(){
        super(App.mainFrame,"数据保护与维护 · Classic",true);
        JPanel content=new JPanel(new BorderLayout(12,12));content.setBorder(new EmptyBorder(18,22,18,22));
        JLabel intro=new JLabel("<html><b>保护账号、消息、联系人、任务和发送历史</b><br>"
            +"备份使用密码加密，包含一致的 SQLite 快照和受管配置、结果资源；请保管好密码。<br>"
            +"恢复在退出后下次开启时执行，暂停计划任务并关闭 AI 接入，原数据备份保留。<br>"
            +"跨设备迁移后请重新核对账号、外部导入文件与计划任务。</html>");
        content.add(intro,BorderLayout.NORTH);
        status.setEditable(false);status.setLineWrap(true);status.setWrapStyleWord(true);
        content.add(new JScrollPane(status),BorderLayout.CENTER);
        JPanel buttons=new JPanel(new GridLayout(0,3,8,8));actions.forEach(buttons::add);content.add(buttons,BorderLayout.SOUTH);
        setContentPane(content);setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        status.setText("请选择操作。备份文件与密码不应一起公开；旧版 Classic 不支持新版凭据密文。");
        backup.addActionListener(e->backup());restore.addActionListener(e->restore());cancel.addActionListener(e->cancel());migration.addActionListener(e->migration());
        diagnostic.addActionListener(e->work(()->ClassicMaintenance.local().diagnosis(),true));
        masked.addActionListener(e->work(()->ClassicMaintenance.local().maskedConfiguration(),true));
        copy.addActionListener(e->{if(copyAllowed)Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(status.getText()),null);});
        clean.addActionListener(e->clean());copy.setEnabled(false);
        pack();setMinimumSize(getSize());setLocationRelativeTo(App.mainFrame);
    }
    private boolean confirm(String text){return JOptionPane.showConfirmDialog(this,text,"Classic 数据保护",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.OK_OPTION;}
    private JFileChooser chooser(){
        JFileChooser c=new JFileChooser();c.setFileFilter(new FileNameExtensionFilter("Classic 加密备份 (*.wpbackup)","wpbackup"));c.setAcceptAllFileFilterUsed(false);return c;
    }
    private char[] password(boolean verify){
        JPasswordField first=new JPasswordField(22),second=new JPasswordField(22);
        JPanel p=new JPanel(new GridLayout(0,1,5,5));p.add(new JLabel("备份密码（10–256 个字符）"));p.add(first);
        if(verify){p.add(new JLabel("再次输入密码"));p.add(second);}
        int result=JOptionPane.showConfirmDialog(this,p,verify?"设置备份密码":"输入备份密码",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE);
        char[] value=first.getPassword(),check=second.getPassword();first.setText("");second.setText("");
        boolean valid=result==JOptionPane.OK_OPTION&&value.length>=10&&value.length<=256&&(!verify||Arrays.equals(value,check));Arrays.fill(check,'\0');
        if(!valid){Arrays.fill(value,'\0');if(result==JOptionPane.OK_OPTION)JOptionPane.showMessageDialog(this,"密码长度不足或两次输入不同。");return null;}
        return value;
    }
    private boolean guard(){if(!ClassicUpdateFiles.hasInstanceLock()){JOptionPane.showMessageDialog(this,"无法确认 Classic 数据目录由本实例独占，请先退出其他实例。");return false;}
        if(!ClassicUpdateGuard.beginUpdate()){JOptionPane.showMessageDialog(this,"正在执行发送或其他维护任务。请等待任务安全结束。");return false;}return true;}
    private void backup(){
        JFileChooser c=chooser();c.setSelectedFile(new java.io.File("wepush-classic-"+LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+".wpbackup"));
        if(c.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        Path output=c.getSelectedFile().toPath();if(!output.toString().endsWith(".wpbackup"))output=Path.of(output+".wpbackup");
        if(!confirm("将账号凭据及历史数据一并加密备份到所选文件。请保管密码，忘记密码无法恢复。"))return;
        char[] password=password(true);if(password==null)return;if(!guard()){Arrays.fill(password,'\0');return;}
        Path dest=output;work(()->{try{App.config.save();ClassicMaintenance.local().backup(dest,password);return "备份已创建并通过验证。请在可靠位置保管备份和密码。";}
            finally{Arrays.fill(password,'\0');ClassicUpdateGuard.cancelUpdate();}},false);
    }
    private void restore(){
        JFileChooser c=chooser();if(c.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        if(!confirm("恢复会在下次正常启动时替换备份包含的本地数据（保留恢复前数据），暂停计划任务并关闭 AI 接入。确认后请不要再进行业务操作，完整退出并重新打开 Classic。继续？"))return;
        char[] password=password(false);if(password==null)return;if(!guard()){Arrays.fill(password,'\0');return;}
        work(()->{boolean staged=false;try{ClassicMaintenance.local().stageRestore(c.getSelectedFile().toPath(),password);staged=true;return "备份已验证并准备恢复。请完整退出 Classic 后重新开启（不要只是关闭到托盘）。在恢复或取消前请勿继续业务操作。";}
            finally{Arrays.fill(password,'\0');if(!staged)ClassicUpdateGuard.cancelUpdate();}},false);
    }
    private void migration(){
        JFileChooser c=new JFileChooser();c.setFileFilter(new FileNameExtensionFilter("SQLite 迁移副本 (*.db)","db"));
        c.setSelectedFile(new java.io.File("wepush-classic-migration-"+LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+".db"));
        if(c.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        Path path=c.getSelectedFile().toPath();if(!path.toString().endsWith(".db"))path=Path.of(path+".db");
        if(!confirm("警告：兼容副本包含明文账号凭据、联系人和业务数据！\n仅在可信设备上用于 Next 或旧版数据导入；不要共享、上传或直接作为旧版 Classic 运行数据库（旧版可能忽略暂停计划标记）。\n原数据库不变，迁移完成后请妥善清除副本。确认导出？"))return;
        if(!guard())return;
        Path target=path;work(()->{try{ClassicMaintenance.local().exportMigrationCopy(target);return "明文迁移副本已导出。仅用于受信任的导入，完成后妥善清除。原数据未改变。";}
            finally{ClassicUpdateGuard.cancelUpdate();}},false);
    }
    private void cancel(){
        if(!confirm("取消待恢复操作？当前业务数据不会改变。"))return;
        work(()->{ClassicMaintenance m=ClassicMaintenance.local();if(!m.pending())return "当前没有待恢复操作。";m.cancelPendingRestore();ClassicUpdateGuard.cancelUpdate();return "待恢复操作已取消。";},false);
    }
    private void clean(){
        try{
            ClassicMaintenance maintenance=ClassicMaintenance.local();List<Path> paths=maintenance.oldLogs();
            if(paths.isEmpty()){status.setText("没有超过 30 天的已轮转运行日志。");return;}
            if(!confirm("删除 "+paths.size()+" 个超过 30 天的 WePush 运行日志？不会删除当前日志、业务历史、发送结果或备份。"))return;
            work(()->"已清理 "+maintenance.cleanOldLogs(paths)+" 个符合条件的旧运行日志。",false);
        }catch(Exception e){status.setText("无法安全检查旧日志。");}
    }
    private void work(Callable<String> task,boolean report){
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);actions.forEach(b->b.setEnabled(false));copyAllowed=false;status.setText("正在处理，请稍候……");
        new SwingWorker<String,Void>(){
            @Override protected String doInBackground()throws Exception{return task.call();}
            @Override protected void done(){try{status.setText(get());copyAllowed=report;}
                catch(Exception error){status.setText("操作未完成。请确认备份密码、磁盘空间和目录权限；原业务数据不会在运行期间被覆盖。");}
                setDefaultCloseOperation(DISPOSE_ON_CLOSE);actions.forEach(b->b.setEnabled(true));copy.setEnabled(copyAllowed);}
        }.execute();
    }
}

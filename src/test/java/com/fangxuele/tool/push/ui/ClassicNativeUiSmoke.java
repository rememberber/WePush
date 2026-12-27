package com.fangxuele.tool.push.ui;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.form.MainWindow;
import com.fangxuele.tool.push.ui.form.TaskForm;
import com.fangxuele.tool.push.update.ClassicBootstrap;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Native three-platform Swing smoke, launched ONLY by scripts/run_classic_ui_smoke.py.
 * Captures app-owned component surfaces (not the user's screen), using a completely
 * fresh profile, local HTTP fixture and the actual dry-run button.
 */
public final class ClassicNativeUiSmoke {
    private static final String DRY_TITLE = "确认空跑测试（不真实发送）";
    private ClassicNativeUiSmoke() {}
    private static void require(boolean ok, String message) {if (!ok) throw new IllegalStateException(message);}
    private static void waitFor(BooleanSupplier condition, int seconds, String name) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while(System.nanoTime()<deadline) {
            if(condition.getAsBoolean()) return;
            Thread.sleep(125);
        }
        throw new IllegalStateException("Timeout: "+name);
    }
    private static void onUi(Checked runnable) throws Exception {
        final Exception[] failure = {null};
        SwingUtilities.invokeAndWait(() -> {try {runnable.run();} catch(Exception ex) {failure[0]=ex;}});
        if(failure[0]!=null) throw failure[0];
    }
    @FunctionalInterface private interface Checked {void run() throws Exception;}
    private static void shot(Component c, Path path) throws Exception {
        require(c.getWidth()>0&&c.getHeight()>0,"Empty UI capture");
        BufferedImage image=new BufferedImage(c.getWidth(),c.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=image.createGraphics();
        try {c.printAll(graphics);} finally {graphics.dispose();}
        ImageIO.write(image,"png",path.toFile());
    }
    private static JOptionPane findPane(Component c) {
        if(c instanceof JOptionPane p)return p;
        if(c instanceof Container cont) for(Component sub:cont.getComponents()){
            JOptionPane p=findPane(sub);if(p!=null)return p;
        }
        return null;
    }
    private static JButton findButton(Component c,String label) {
        if(c instanceof JButton b && label.equals(b.getText()))return b;
        if(c instanceof Container t)for(Component child:t.getComponents()){
            JButton b=findButton(child,label);if(b!=null)return b;
        }
        return null;
    }
    private static void captureDialog(JDialog d,Path path,int w,int h)throws Exception {
        try {d.pack();d.setSize(w,h);d.validate();shot(d.getContentPane(),path);}
        finally {d.dispose();}
    }

    public static void main(String[] args) throws Exception {
        require(args.length==2,"expected isolated base and output directory");
        Path base=Path.of(args[0]).toRealPath(), home=Path.of(System.getProperty("user.home")).toRealPath();
        require(base.getFileName().toString().startsWith("wepush-classic-native-ui-")&&home.equals(base.resolve("home")),"refusing non-isolated profile");
        Path output=Path.of(args[1]).toAbsolutePath();Files.createDirectories(output);
        Path db=home.resolve(".WePush5/WePush.db");
        require(!Files.exists(db),"native UI smoke requires a fresh database");
        AtomicInteger delivered=new AtomicInteger();
        HttpServer receiver=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        receiver.createContext("/fixture",exchange->{delivered.incrementAndGet();exchange.sendResponseHeaders(200,-1);exchange.close();});receiver.start();
        boolean passed=false;
        try {
            ClassicBootstrap.main(new String[0]);
            waitFor(()->App.mainFrame!=null&&App.mainFrame.isReady()&&App.mainFrame.getContentPane()==MainWindow.getInstance().getMainPanel()&&App.mainFrame.isShowing(),35,"real main window");
            Thread.sleep(500);
            JTabbedPane tabs=MainWindow.getInstance().getTabbedPane();
            onUi(()->{
                require(tabs.getTabCount()>=7,"workbench tab not added");
                require(tabs.getComponentAt(0)==MainWindow.getInstance().getAboutPanel(),"original homepage moved or replaced");
                boolean workbench=false;for(int i=0;i<tabs.getTabCount();i++)if(tabs.getTitleAt(i).contains("工作台"))workbench=true;
                require(workbench,"workbench navigation missing");
                tabs.setSelectedIndex(1);
                var channels=com.fangxuele.tool.push.ui.form.MessageTypeForm.getInstance();
                require(channels.channelButtons().size()==27,"channel catalog lost entries");
                channels.getChannelSearch().setText("HTTP");
                App.mainFrame.validate();
                require(channels.getHttpRadioButton().isShowing(),"HTTP channel search inaccessible");
                require(!channels.getEMailRadioButton().isShowing(),"channel search failed to filter email");
                channels.getChannelSearch().setText("");
            });
            for(int[] size: new int[][]{{1280,800},{960,650}}) {
                onUi(()->{App.mainFrame.setExtendedState(Frame.NORMAL);App.mainFrame.setSize(size[0],size[1]);App.mainFrame.validate();});
                int count=tabs.getTabCount();
                for(int tab=0;tab<count;tab++) {
                    final int index=tab;
                    onUi(()->{tabs.setSelectedIndex(index);App.mainFrame.validate();});
                    Thread.sleep(180);
                    onUi(()->{
                        Container content=App.mainFrame.getContentPane();
                        if(index==5) {
                            TaskForm task=TaskForm.getInstance();
                            for(JButton action:new JButton[]{task.getNewTaskButton(),task.getModifyButton(),task.getCopyTaskButton(),task.getDeleteButton(),task.getStartDryRunButton(),task.getStartButton(),task.getToggleScheduleButton(),task.getTaskHisDetailButton(),task.getRetryFailedButton(),task.getStopButton(),task.getHisDeleteButton()}) {
                                Rectangle relative=SwingUtilities.convertRectangle(action.getParent(),action.getBounds(),content);
                                require(action.isShowing() && relative.width>0 && relative.height>0 &&
                                    new Rectangle(0,0,content.getWidth(),content.getHeight()).contains(relative),
                                    "Task toolbar action clipped: "+action.getText()+" at "+size[0]);
                            }
                        }
                        shot(content,output.resolve(size[0]+"-tab-"+index+".png"));
                    });
                }
            }

            // Check actual preferences, task creation and privacy maintenance dialogs at compact width.
            onUi(()->{
                captureDialog(new com.fangxuele.tool.push.ui.dialog.SettingDialog(),output.resolve("960-settings.png"),900,620);
                captureDialog(new com.fangxuele.tool.push.ui.dialog.NewTaskDialog(),output.resolve("960-new-task.png"),900,620);
                captureDialog(new com.fangxuele.tool.push.ui.dialog.ClassicMaintenanceDialog(),output.resolve("960-maintenance.png"),900,620);
            });
            // Exercise the new workbench's offline preview; approve nothing and send nothing.
            AtomicInteger practiceSeen=new AtomicInteger();
            onUi(()->tabs.setSelectedIndex(6));
            SwingUtilities.invokeLater(()->{
                JButton example=findButton(tabs.getSelectedComponent(),"体验示例");
                require(example!=null,"offline practice shortcut missing");
                Timer t=new Timer(100,event->{
                    for(Window window:Window.getWindows())if(window instanceof JDialog d&&d.isShowing()&&d.getTitle().contains("新手安全演练")){
                        try{shot(d.getContentPane(),output.resolve("offline-practice.png"));}catch(Exception ex){throw new IllegalStateException(ex);}
                        practiceSeen.incrementAndGet();
                        JOptionPane pane=findPane(d);if(pane!=null)pane.setValue(JOptionPane.OK_OPTION);else d.dispose();
                        ((Timer)event.getSource()).stop();
                    }
                });t.start();example.doClick();
            });
            waitFor(()->practiceSeen.get()==1,10,"offline workbench practice");
            require(delivered.get()==0,"offline practice must not deliver");

            // A local-only synthetic task. All fields needed by the legacy sender are provided.
            MybatisUtil.withSessionLock(()->{
                try(var session=MybatisUtil.openTransactionSession();var statement=session.getConnection().createStatement()) {
                    com.fangxuele.tool.push.domain.TAccount account=new com.fangxuele.tool.push.domain.TAccount();
                    account.setId(1);account.setMsgType(13);account.setAccountName("UI fixture");account.setAccountConfig("{\"useProxy\":false}");
                    session.getMapper(com.fangxuele.tool.push.dao.TAccountMapper.class).insert(account);
                    try(PreparedStatement m=session.getConnection().prepareStatement("INSERT INTO t_msg(id,msg_type,account_id,msg_name,content,create_time,modified_time) VALUES(1,13,1,'Fixture notification',?,datetime('now'),datetime('now'))")){
                        m.setString(1,"{\"url\":\"http://127.0.0.1:"+receiver.getAddress().getPort()+"/fixture\",\"method\":\"POST\",\"bodyType\":\"text/plain\",\"body\":\"isolated UI dry run\",\"params\":\"[]\",\"headers\":\"[]\",\"cookies\":\"[]\"}");
                        m.executeUpdate();
                    }
                    statement.executeUpdate("INSERT INTO t_people(id,msg_type,account_id,people_name,create_time,modified_time) VALUES(1,13,1,'Fixture group',datetime('now'),datetime('now'))");
                    statement.executeUpdate("INSERT INTO t_people_data(id,people_id,pin,var_data,create_time,modified_time) VALUES(1,1,'fixture-a','[\"fixture-a\"]',datetime('now'),datetime('now')),(2,1,'fixture-b','[\"fixture-b\"]',datetime('now'),datetime('now'))");
                    statement.executeUpdate("INSERT INTO t_task(id,title,msg_type,account_id,message_id,people_id,task_mode,task_period,thread_cnt,max_thread_cnt,result_alert,save_result,interval_push,reimport_people,schedule_enabled,create_time,modified_time) VALUES(1,'UI fixture only',13,1,1,1,1,1,2,2,0,0,0,0,0,datetime('now'),datetime('now'))");
                    // Raw JDBC statements are not tracked as dirty by MyBatis; force the explicit commit.
                    session.commit(true);
                } catch(Exception e) {throw new IllegalStateException(e);}
                return null;
            });
            TaskForm form=TaskForm.getInstance();
            onUi(()->{App.mainFrame.setSize(1280,800);tabs.setSelectedIndex(5);TaskForm.initTaskListTable();App.mainFrame.validate();});
            waitFor(()->form.getTaskListTable().getRowCount()>0,10,"task list");
            onUi(()->{
                form.getTaskListTable().setRowSelectionInterval(0,0);
                form.getTaskListTable().dispatchEvent(new MouseEvent(form.getTaskListTable(),MouseEvent.MOUSE_PRESSED,System.currentTimeMillis(),0,5,5,1,false));
            });
            Thread.sleep(250);
            onUi(()->shot(App.mainFrame.getContentPane(),output.resolve("task-before.png")));
            AtomicInteger confirmation=new AtomicInteger();
            SwingUtilities.invokeLater(()->{
                Timer timer=new Timer(100,event->{
                    for(Window window:Window.getWindows()) if(window instanceof JDialog d&&d.isShowing()&&DRY_TITLE.equals(d.getTitle())) {
                        JOptionPane p=findPane(d);
                        if(p==null)continue;
                        try {shot(d.getContentPane(),output.resolve("dry-confirmation.png"));} catch(Exception e){throw new IllegalStateException(e);}
                        confirmation.incrementAndGet();p.setValue(JOptionPane.YES_OPTION);
                        ((Timer)event.getSource()).stop();
                    }
                });
                timer.start();
                form.getStartDryRunButton().doClick();
            });
            waitFor(()->{
                try(var c=DriverManager.getConnection("jdbc:sqlite:"+db);var s=c.createStatement();
                    var r=s.executeQuery("SELECT dry_run,total_cnt,success_cnt,fail_cnt,status FROM t_task_his ORDER BY id DESC LIMIT 1")){
                    return r.next()&&r.getInt(1)==1&&r.getInt(2)==2&&r.getInt(3)==2&&r.getInt(4)==0&&r.getInt(5)==30;
                }catch(Exception ex){return false;}
            },35,"two synthetic dry-run recipients");
            require(confirmation.get()==1,"dry run confirmation was not explicitly shown once");
            require(delivered.get()==0,"Dry Run must never deliver to local HTTP fixture");
            Thread.sleep(300);
            onUi(()->shot(App.mainFrame.getContentPane(),output.resolve("task-after.png")));
            System.out.println("CLASSIC_NATIVE_UI_OK: original homepage, workbench, "+tabs.getTabCount()+" tabs, 2/2 dry-run, 0 deliveries");
            passed=true;
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
        } finally {
            receiver.stop(0);
            if(App.mainFrame!=null) onUi(()->App.mainFrame.dispose());
            System.exit(passed?0:1);
        }
    }
}

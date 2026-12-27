package com.fangxuele.tool.push.util;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.Init;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.update.*;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import javax.swing.*;
import java.awt.Desktop;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Single verified download/install state machine shared by silent and manual update UI. */
@Slf4j
public class UpdateDownloadManager {
    public enum Status { IDLE, DOWNLOADING, READY, INSTALLING, MANUAL, ERROR }
    private static final UpdateDownloadManager INSTANCE=new UpdateDownloadManager();
    private final List<Consumer<UpdateDownloadManager>> listeners=new CopyOnWriteArrayList<>();
    @Getter private volatile Status status=Status.IDLE;
    @Getter private volatile String version;
    @Getter private volatile File downloadedFile;
    @Getter private volatile int percent;
    @Getter private volatile String releaseNotesHtml;
    @Getter private volatile String message="";
    private volatile ClassicUpdateTrust.Asset verifiedAsset;
    private UpdateDownloadManager(){}
    public static UpdateDownloadManager getInstance(){return INSTANCE;}
    public void addListener(Consumer<UpdateDownloadManager> listener){listeners.add(listener);listener.accept(this);}
    public void removeListener(Consumer<UpdateDownloadManager> listener){listeners.remove(listener);}
    public void startSilentDownload(String newVersion,String notes){
        try{if(ClassicUpdateTrust.compare(newVersion,UiConsts.APP_VERSION)<=0)return;}catch(Exception e){return;}
        synchronized(this){
            if(status==Status.DOWNLOADING||status==Status.INSTALLING)return;
            if(newVersion.equals(version)&&status==Status.READY&&downloadedFile!=null&&downloadedFile.isFile()){
                if(notes!=null)releaseNotesHtml=notes;notifyListeners();return;
            }
            version=newVersion;if(notes!=null)releaseNotesHtml=notes;downloadedFile=null;verifiedAsset=null;percent=0;message="";status=Status.DOWNLOADING;
        }
        notifyListeners();
        Thread.ofVirtual().name("classic-update-download").start(()->{
            try{
                if(!ClassicRestartUpdate.supported()) {status=Status.MANUAL;message="当前安装位置需使用官方安装包手动升级";return;}
                ClassicUpdateTrust.Asset asset=ClassicUpdateTrust.fetch(newVersion,UiConsts.APP_VERSION);
                Path file=ClassicUpdateTrust.download(asset,ClassicUpdateFiles.cache(),pct->{percent=pct;notifyListeners();});
                verifiedAsset=asset;downloadedFile=file.toFile();percent=100;status=Status.READY;message="下载完成，签名与完整性校验通过";
            }catch(Exception e){log.warn("Classic verified update download failed",e);message="更新包未能通过验证，未安装。请稍后重试或打开官方发行页。";status=Status.ERROR;percent=0;}
            finally{notifyListeners();}
        });
    }
    public void openReleasePage(){
        try{if(version==null)throw new IllegalStateException("暂无新版本");Desktop.getDesktop().browse(ClassicUpdateTrust.releasePage(version));}
        catch(Exception e){JOptionPane.showMessageDialog(App.mainFrame,"请访问官方 GitHub Release 页面","提示",JOptionPane.INFORMATION_MESSAGE);}
    }
    public void installAndExit(){
        final ClassicUpdateTrust.Asset asset;final Path archive;
        synchronized(this){
            if(status==Status.MANUAL||status==Status.ERROR){openReleasePage();return;}
            if(status!=Status.READY||verifiedAsset==null||downloadedFile==null)throw new IllegalStateException("更新包未就绪");
            asset=verifiedAsset;archive=downloadedFile.toPath();status=Status.INSTALLING;message="正在准备安全替换，请稍候…";
        }
        notifyListeners();
        Thread.ofVirtual().name("classic-update-prepare").start(()->{
            Path stage=null;boolean guard=false;
            try{
                // Preparation does not interrupt tasks; acquire the send guard only for the final handoff.
                stage=ClassicRestartUpdate.prepare(asset,archive);
                if(!ClassicUpdateGuard.beginUpdate())throw new IllegalStateException("当前有任务正在执行，请等待完成或手动停止任务后再重启安装。");guard=true;
                ClassicRestartUpdate.startHelper(stage);
                final Path prepared=stage;
                SwingUtilities.invokeLater(()->{
                    try{App.mainFrame.setEnabled(false);Init.shutdown();}
                    catch(Exception error){ClassicRestartUpdate.abandon(prepared);ClassicUpdateGuard.cancelUpdate();status=Status.READY;message="无法安全退出，未替换应用";App.mainFrame.setEnabled(true);notifyListeners();JOptionPane.showMessageDialog(App.mainFrame,message,"更新失败",JOptionPane.ERROR_MESSAGE);}
                });
            }catch(Exception e){
                if(stage!=null)ClassicRestartUpdate.abandon(stage);if(guard)ClassicUpdateGuard.cancelUpdate();
                log.warn("Classic restart update preparation failed",e);status=Status.READY;message=e.getMessage()==null?"无法安全准备更新":e.getMessage();notifyListeners();
                SwingUtilities.invokeLater(()->JOptionPane.showMessageDialog(App.mainFrame,message,"暂未安装更新",JOptionPane.WARNING_MESSAGE));
            }
        });
    }
    private void notifyListeners(){if(SwingUtilities.isEventDispatchThread())fireListeners();else SwingUtilities.invokeLater(this::fireListeners);}
    private void fireListeners(){for(var l:listeners)try{l.accept(this);}catch(Exception e){log.warn("更新状态监听异常",e);}}
}

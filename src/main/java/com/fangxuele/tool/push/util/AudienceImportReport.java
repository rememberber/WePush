package com.fangxuele.tool.push.util;

import javax.swing.*;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.CancellationException;

/** Local, first-error diagnostic without raw recipient values, credentials, SQL, or source paths. */
public final class AudienceImportReport {
    private AudienceImportReport(){}
    public static final class InvalidRow extends IllegalArgumentException {
        private final long row;
        private final String field,reason;
        private InvalidRow(long row,String field,String reason){
            super((row>0?"第 "+row+" 条记录":"来源")+" · "+field+" · "+reason);
            this.row=row;this.field=field;this.reason=reason;
        }
    }
    public static InvalidRow invalid(long row,String field,String safeReason){return new InvalidRow(row,field,safeReason);}
    public static RuntimeException sourceRow(RuntimeException failure,long row){
        if(failure instanceof InvalidRow invalid)return invalid(row,invalid.field,invalid.reason);
        return failure;
    }
    public static String text(Throwable error){
        InvalidRow invalid=null;
        int depth=0;
        for(Throwable current=error;current!=null&&depth++<20;current=current.getCause()){
            if(current instanceof InvalidRow record){invalid=record;break;}
            if(current.getCause()==current)break;
        }
        String header="WePush Classic 人群导入错误报告\n状态：未提交，原人群保持不变\n范围：首个已发现的错误（未遍历后续记录）\n";
        if(invalid!=null)return header+"行号（记录序号）："+(invalid.row>0?String.valueOf(invalid.row):"未知")+"\n字段："+invalid.field+"\n原因："+invalid.reason+"\n";
        if(error instanceof CancellationException)return header+"行号：不适用\n字段：操作\n原因：用户取消导入\n";
        // Provider or JDBC exception messages can contain user records or credentials; omit them.
        return header+"行号：未知\n字段：来源或事务\n原因：读取、校验或保存未完成，请检查来源格式、权限、连接或数据冲突；修正后重新导入。\n";
    }
    public static void showFailure(Component parent,Throwable error){
        if(error instanceof CancellationException){JOptionPane.showMessageDialog(parent,"导入已取消，原人群保持不变。");return;}
        String report=text(error);
        JTextArea area=new JTextArea(report,9,55);area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);
        int choice=JOptionPane.showOptionDialog(parent,new JScrollPane(area),"导入未完成",JOptionPane.DEFAULT_OPTION,JOptionPane.WARNING_MESSAGE,
                null,new String[]{"复制报告","保存报告…","关闭"},"关闭");
        try{
            if(choice==0){Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(report),null);}
            if(choice==1){
                JFileChooser chooser=new JFileChooser();chooser.setSelectedFile(new java.io.File("wepush-import-error.txt"));
                if(chooser.showSaveDialog(parent)!=JFileChooser.APPROVE_OPTION)return;
                Path path=chooser.getSelectedFile().toPath();
                if(!path.getFileName().toString().endsWith(".txt"))path=path.resolveSibling(path.getFileName()+".txt");
                if(Files.exists(path)){
                    JOptionPane.showMessageDialog(parent,"文件已存在，请选择新名称，未覆盖。");return;
                }
                Files.writeString(path,report,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
                JOptionPane.showMessageDialog(parent,"错误报告已保存。");
            }
        }catch(Exception ignored){JOptionPane.showMessageDialog(parent,"报告未成功复制或保存，请重试。");}
    }
}

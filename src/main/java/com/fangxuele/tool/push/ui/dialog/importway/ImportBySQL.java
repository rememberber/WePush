package com.fangxuele.tool.push.ui.dialog.importway;

import cn.hutool.core.lang.UUID;
import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.db.DbUtil;
import cn.hutool.db.Entity;
import cn.hutool.db.handler.EntityListHandler;
import cn.hutool.db.sql.SqlExecutor;
import cn.hutool.json.JSONUtil;
import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import com.fangxuele.tool.push.logic.PeopleImportWayEnum;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.form.PeopleEditForm;
import com.fangxuele.tool.push.util.ComponentUtil;
import com.fangxuele.tool.push.util.HikariUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.AudienceImportStage;
import com.fangxuele.tool.push.util.AudienceImportReport;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import org.apache.commons.lang3.StringUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.sql.Connection;
import java.util.List;
import java.util.Set;

public class ImportBySQL extends JDialog {
    private JPanel contentPane;
    private JButton buttonCancel;
    private JButton importFromSqlButton;
    private JTextArea importFromSqlTextArea;

    private static final Log logger = LogFactory.get();

    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);
    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);

    private Integer peopleId;

    public ImportBySQL(Integer peopleId) {
        super(App.mainFrame, "通过SQL导入人群");
        setContentPane(contentPane);
        setModal(true);
        ComponentUtil.setPreferSizeAndLocateToCenter(this, 0.4, 0.4);
        getRootPane().setDefaultButton(importFromSqlButton);

        this.peopleId = peopleId;

        importFromSqlButton.setIcon(new FlatSVGIcon("icon/import.svg"));

        // 获取上一次导入的配置
        TPeopleImportConfig tPeopleImportConfig = peopleImportConfigMapper.selectByPeopleId(peopleId);
        if (tPeopleImportConfig != null) {
            importFromSqlTextArea.setText(tPeopleImportConfig.getLastSql());
        }

        importFromSqlButton.addActionListener(e -> onOK());

        buttonCancel.addActionListener(e -> onCancel());

        // call onCancel() when cross is clicked
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                onCancel();
            }
        });

        // call onCancel() on ESCAPE
        contentPane.registerKeyboardAction(e -> onCancel(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
    }

    private void onOK() {
        // add your code here
        String sql = importFromSqlTextArea.getText();

        PeopleEditForm peopleEditForm = PeopleEditForm.getInstance();

        if (StringUtils.isBlank(App.config.getMysqlUrl()) || StringUtils.isBlank(App.config.getMysqlUser())) {
            JOptionPane.showMessageDialog(App.mainFrame, "请先在设置中填写并保存MySQL的配置信息！", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            peopleEditForm.getImportButton().setEnabled(true);
            return;
        }
        if (StringUtils.isBlank(sql)) {
            JOptionPane.showMessageDialog(App.mainFrame, "请先填写要执行导入的SQL！", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            peopleEditForm.getImportButton().setEnabled(true);
            return;
        }

        String recipient=JOptionPane.showInputDialog(this,"接收人字段：列号（从 1 开始）或 SQL 字段别名","1");
        if(recipient==null)return;
        ThreadUtil.execute(() -> runImport(sql,recipient,false));

        dispose();
    }

    private void onCancel() {
        dispose();
    }

    /**
     * 通过SQL导入
     */
    public void importFromSql(String querySql, Boolean clear, Boolean silence) {
        String recipient="1";
        if(Boolean.TRUE.equals(silence)){
            TPeopleImportConfig cfg=AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
            if(StringUtils.isNotBlank(cfg.getLastWayConfig()))recipient=JSONUtil.parseObj(cfg.getLastWayConfig()).getStr("recipientColumn","1");
        }
        runImport(querySql,recipient,Boolean.TRUE.equals(silence));
    }
    private void runImport(String sql,String recipient,boolean silent) {
        PeopleEditForm form=silent?null:PeopleEditForm.getInstance();
        if(form!=null)UiThreadUtil.runOnUi(()->{
            form.getImportButton().setEnabled(false);
            form.getMemberTabImportProgressBar().setIndeterminate(true);
            form.getMemberTabImportProgressBar().setVisible(true);
        });
        try {
            validateSelect(sql);
            String now=SqliteUtil.nowDateForSqlite(), version=UUID.fastUUID().toString(true);
            TPeopleImportConfig config=new TPeopleImportConfig();
            config.setPeopleId(peopleId);config.setLastWay(String.valueOf(PeopleImportWayEnum.BY_SQL_CODE));
            config.setLastSql(sql);config.setLastWayConfig(JSONUtil.createObj().set("recipientColumn",recipient).toString());
            config.setAppVersion(UiConsts.APP_VERSION);config.setLastDataVersion(version);config.setModifiedTime(now);
            try(AudienceImportStage stage=new AudienceImportStage(config,silent)){
                try(Connection conn=HikariUtil.getConnection()){
                    conn.setReadOnly(true);
                    try(java.sql.PreparedStatement statement=conn.prepareStatement(sql)){
                        statement.setQueryTimeout(60);
                        statement.setFetchSize(1000);
                        statement.setMaxRows(500001);
                        try(java.sql.ResultSet rs=statement.executeQuery()){
                            java.sql.ResultSetMetaData meta=rs.getMetaData();int cols=meta.getColumnCount();
                            int index=-1;
                            try{index=Integer.parseInt(recipient.trim());}catch(NumberFormatException e){
                                for(int i=1;i<=cols;i++)if(meta.getColumnLabel(i).equalsIgnoreCase(recipient.trim())){
                                    if(index!=-1)throw AudienceImportReport.invalid(-1,"SQL 字段映射","接收人别名存在重复");index=i;
                                }
                            }
                            if(index<=0||index>cols)throw AudienceImportReport.invalid(-1,"SQL 字段映射","未找到接收人字段");
                            while(rs.next()){
                                String[] fields=new String[cols];fields[0]=rs.getString(index);int next=1;
                                for(int i=1;i<=cols;i++)if(i!=index){String field=rs.getString(i);fields[next++]=field==null?"":field;}
                                stage.add(ImportByFile.dataRow(peopleId,fields,version,now));
                            }
                        }
                    }
                }
                stage.commit();
            }
            if(form!=null)UiThreadUtil.runOnUi(()->{
                PeopleEditForm.refreshIfSelected(peopleId);
                JOptionPane.showMessageDialog(App.mainFrame,"导入完成！","完成",JOptionPane.INFORMATION_MESSAGE);
            });
        }catch(Exception ex){
            if(silent)throw new IllegalStateException("SQL 自动刷新失败，原人群保持不变",ex);
            UiThreadUtil.runOnUi(()->AudienceImportReport.showFailure(App.mainFrame,ex));
        }finally{
            if(form!=null)UiThreadUtil.runOnUi(()->{
                form.getImportButton().setEnabled(true);form.getMemberTabImportProgressBar().setVisible(false);form.getMemberTabImportProgressBar().setIndeterminate(false);
            });
        }
    }
    static void validateSelect(String sql) {
        // JDBC read-only mode is supplemented by a conservative single SELECT allowlist.
        if(sql==null||!sql.stripLeading().matches("(?is)SELECT\\s+.*")||sql.contains(";")||sql.contains("/*")||sql.contains("--")||sql.matches("(?is).*\\b(INTO|UPDATE|DELETE|INSERT|REPLACE|DROP|ALTER|CREATE|TRUNCATE|CALL|LOCK|EXEC|EXECUTE|GRANT|REVOKE)\\b.*"))
            throw AudienceImportReport.invalid(-1,"SQL","仅支持单条只读 SELECT，请移除分号、注释和写操作");
    }

    {
// GUI initializer generated by IntelliJ IDEA GUI Designer
// >>> IMPORTANT!! <<<
// DO NOT EDIT OR ADD ANY CODE HERE!
        $$$setupUI$$$();
    }

    /**
     * Method generated by IntelliJ IDEA GUI Designer
     * >>> IMPORTANT!! <<<
     * DO NOT edit this method OR call it in your code!
     *
     * @noinspection ALL
     */
    private void $$$setupUI$$$() {
        contentPane = new JPanel();
        contentPane.setLayout(new GridLayoutManager(2, 1, new Insets(10, 10, 10, 10), -1, -1));
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 2, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, 1, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel1.add(spacer1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 2, new Insets(0, 0, 0, 0), -1, -1));
        panel1.add(panel2, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        buttonCancel = new JButton();
        buttonCancel.setText("取消");
        panel2.add(buttonCancel, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        importFromSqlButton = new JButton();
        importFromSqlButton.setText("导入");
        panel2.add(importFromSqlButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel3, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        importFromSqlTextArea = new JTextArea();
        importFromSqlTextArea.setLineWrap(true);
        importFromSqlTextArea.setWrapStyleWord(true);
        panel3.add(importFromSqlTextArea, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_WANT_GROW, null, new Dimension(40, 50), null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return contentPane;
    }

    public void reImport() {
        TPeopleImportConfig tPeopleImportConfig = AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
        importFromSql(tPeopleImportConfig.getLastSql(), true, true);
        dispose();
    }
}

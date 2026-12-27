package com.fangxuele.tool.push.ui.dialog.importway;

import cn.hutool.core.io.file.FileReader;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.json.JSONUtil;
import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.util.ClassicExcelReader;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import com.fangxuele.tool.push.logic.PeopleImportWayEnum;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.form.PeopleEditForm;
import com.fangxuele.tool.push.util.ComponentUtil;
import com.fangxuele.tool.push.util.FileCharSetUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.AudienceImportStage;
import com.fangxuele.tool.push.util.AudienceImportReport;
import com.fangxuele.tool.push.util.AudienceFileSource;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import com.opencsv.CSVReader;
import org.apache.commons.lang3.StringUtils;

import javax.swing.*;
import javax.swing.filechooser.FileFilter;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.*;

public class ImportByFile extends JDialog {
    private JPanel contentPane;
    private JButton buttonCancel;
    private JLabel importFromFileLabel;
    private JTextField memberFilePathField;
    private JButton memberImportExploreButton;
    private JButton importFromFileButton;

    private static final Log logger = LogFactory.get();

    public static final String TXT_FILE_DATA_SEPERATOR_REGEX = "\\|";

    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);
    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);

    private Integer peopleId;

    public ImportByFile(Integer peopleId) {
        super(App.mainFrame, "通过文件导入人群");
        setContentPane(contentPane);
        setModal(true);
        ComponentUtil.setPreferSizeAndLocateToCenter(this, 0.4, 0.2);
        getRootPane().setDefaultButton(importFromFileButton);

        this.peopleId = peopleId;

        importFromFileButton.setIcon(new FlatSVGIcon("icon/import.svg"));

        // 获取上一次导入的配置
        TPeopleImportConfig tPeopleImportConfig = peopleImportConfigMapper.selectByPeopleId(peopleId);
        if (tPeopleImportConfig != null) {
            memberFilePathField.setText(tPeopleImportConfig.getLastFilePath());
        }

        // 文件浏览按钮
        memberImportExploreButton.addActionListener(e -> {
            File beforeFile = new File(memberFilePathField.getText());
            JFileChooser fileChooser;

            if (beforeFile.exists()) {
                fileChooser = new JFileChooser(beforeFile);
            } else {
                fileChooser = new JFileChooser();
            }

            FileFilter filter = new FileNameExtensionFilter("TXT / CSV / TSV / Excel", "txt", "csv", "tsv", "xlsx", "xls");
            fileChooser.setFileFilter(filter);

            int approve = fileChooser.showOpenDialog(App.mainFrame);
            if (approve == JFileChooser.APPROVE_OPTION) {
                memberFilePathField.setText(fileChooser.getSelectedFile().getAbsolutePath());
            }

        });

        importFromFileButton.addActionListener(e -> onOK());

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
        String filePath = memberFilePathField.getText();
        if (StringUtils.isBlank(filePath)) {
            JOptionPane.showMessageDialog(PeopleEditForm.getInstance().getMainPanel(), "请填写或点击浏览按钮选择要导入的文件的路径！", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        AudienceFileSource.Options options = chooseOptions(new File(filePath));
        if (options == null) return;
        ThreadUtil.execute(() -> runImport(filePath, options, false));

        dispose();
    }

    private void onCancel() {
        dispose();
    }

    /**
     * 通过文件导入
     */
    public void importFromFile(String filePath, Boolean clear, Boolean silence) {
        AudienceFileSource.Options options = AudienceFileSource.legacy(new File(filePath));
        if (Boolean.TRUE.equals(silence)) {
            TPeopleImportConfig config = AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
            if (StringUtils.isNotBlank(config.getLastWayConfig())) {
                var saved=JSONUtil.parseObj(config.getLastWayConfig());
                options=new AudienceFileSource.Options(saved.getBool("header",false), saved.getStr("recipientColumn","1"),saved.getStr("encoding","自动"));
            }
        }
        runImport(filePath, options, Boolean.TRUE.equals(silence));
    }

    private AudienceFileSource.Options chooseOptions(File file) {
        JCheckBox header=new JCheckBox("首行是表头（不作为接收人）",AudienceFileSource.legacy(file).header());
        JTextField recipient=new JTextField("1",15);
        JComboBox<String> charset=new JComboBox<>(new String[]{"自动","UTF-8","GB18030","UTF-16","UTF-16LE","UTF-16BE"});
        JPanel fields=new JPanel(new GridLayout(0,1,4,4));
        fields.add(header);fields.add(new JLabel("接收人字段：列号（从 1 开始）或准确表头名称"));fields.add(recipient);
        fields.add(new JLabel("文本编码（Excel 无需选择）"));fields.add(charset);
        if(JOptionPane.showConfirmDialog(this,fields,"导入字段设置",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return null;
        return new AudienceFileSource.Options(header.isSelected(),recipient.getText(),(String)charset.getSelectedItem());
    }

    private void runImport(String filePath, AudienceFileSource.Options options, boolean silence) {
        PeopleEditForm form = silence ? null : PeopleEditForm.getInstance();
        if (form != null) UiThreadUtil.runOnUi(() -> {
            form.getImportButton().setEnabled(false);
            form.getMemberTabImportProgressBar().setVisible(true);
            form.getMemberTabImportProgressBar().setIndeterminate(true);
        });
        try {
            String now=SqliteUtil.nowDateForSqlite(), version=UUID.fastUUID().toString(true);
            TPeopleImportConfig cfg=new TPeopleImportConfig();
            cfg.setPeopleId(peopleId);cfg.setLastWay(String.valueOf(PeopleImportWayEnum.BY_FILE_CODE));
            cfg.setLastFilePath(filePath);cfg.setAppVersion(UiConsts.APP_VERSION);
            cfg.setLastDataVersion(version);cfg.setModifiedTime(now);
            cfg.setLastWayConfig(JSONUtil.createObj().set("header",options.header()).set("recipientColumn",options.recipientColumn()).set("encoding",options.encoding()).toString());
            try (AudienceImportStage stage=new AudienceImportStage(cfg,silence)) {
                AudienceFileSource.read(new File(filePath),options, values -> stage.add(dataRow(peopleId,values,version,now)));
                stage.commit();
            }
            if (form != null) UiThreadUtil.runOnUi(() -> {
                PeopleEditForm.refreshIfSelected(peopleId);
                JOptionPane.showMessageDialog(form.getMainPanel(),"导入完成！","完成",JOptionPane.INFORMATION_MESSAGE);
            });
        } catch (Exception ex) {
            if (silence) throw new IllegalStateException("文件刷新失败，原人群保持不变",ex);
            UiThreadUtil.runOnUi(() -> AudienceImportReport.showFailure(form.getMainPanel(),ex));
        } finally {
            if(form!=null)UiThreadUtil.runOnUi(() -> {
                form.getMemberTabImportProgressBar().setIndeterminate(false);
                form.getMemberTabImportProgressBar().setVisible(false);
                form.getImportButton().setEnabled(true);
            });
        }
    }

    public static TPeopleData dataRow(Integer peopleId,String[] values,String version,String now){
        TPeopleData data=new TPeopleData();data.setPeopleId(peopleId);if(values[0]!=null)values[0]=values[0].trim();data.setPin(values[0]);
        data.setVarData(JSONUtil.toJsonStr(values));data.setDataVersion(version);data.setAppVersion(UiConsts.APP_VERSION);
        data.setCreateTime(now);data.setModifiedTime(now);return data;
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
        importFromFileButton = new JButton();
        importFromFileButton.setText("导入");
        panel2.add(importFromFileButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 3, new Insets(0, 0, 0, 0), -1, -1));
        contentPane.add(panel3, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        importFromFileLabel = new JLabel();
        importFromFileLabel.setHorizontalAlignment(11);
        importFromFileLabel.setHorizontalTextPosition(4);
        importFromFileLabel.setText("文件路径（*.txt,*.csv,*.xlsx）");
        panel3.add(importFromFileLabel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberFilePathField = new JTextField();
        panel3.add(memberFilePathField, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        memberImportExploreButton = new JButton();
        memberImportExploreButton.setText("...");
        panel3.add(memberImportExploreButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return contentPane;
    }

    public void reImport() {
        TPeopleImportConfig tPeopleImportConfig = AudienceImportStage.requireReplayable(peopleImportConfigMapper.selectByPeopleId(peopleId));
        importFromFile(tPeopleImportConfig.getLastFilePath(), true, true);
        dispose();
    }
}

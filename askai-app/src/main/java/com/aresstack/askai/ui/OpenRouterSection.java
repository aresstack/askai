package com.aresstack.askai.ui;

import com.aresstack.askai.modelport.ModelPortSettings;
import com.aresstack.askai.modelport.ModelProviderSettings;
import com.aresstack.askai.modelport.ModelProviderSettingsRepository;
import com.aresstack.askai.modelport.OpenRouterModels;
import com.aresstack.askai.modelport.OpenRouterSettings;
import com.aresstack.askai.modelport.provider.OpenAiCompatibleModelProvider;
import com.aresstack.comiccontrols.control.ComicButton;
import com.aresstack.comiccontrols.control.ComicControls;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The OpenRouter part of the model provider page: the key (stored encrypted, else the environment variable
 * {@value OpenRouterModels#KEY_ENVIRONMENT_VARIABLE}), the concurrent calls per model, OpenRouter's routing
 * (quantizations, preferred services, fallbacks) and the model per task. A task without its own OpenRouter model
 * runs its Ollama model translated; the table shows what that is, a substitute marked as one. Embeddings, the
 * reranker and the chat window stay local with OpenRouter. The page's save takes {@link #settings} and
 * {@link #typedKey}.
 */
final class OpenRouterSection extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final String[] COLUMNS = {"Task (slot)", "Ollama model", "OpenRouter model (empty = translated)"};
    static final int OLLAMA_COLUMN = 1;
    static final int MODEL_COLUMN = 2;

    private final ModelProviderSettingsRepository repository;
    private final OpenAiCompatibleModelProvider.ConnectionOpener connections;
    private final Executor background;
    private final Executor ui;
    private final JPasswordField key = ComicControls.passwordField(32);
    private final JLabel keyState = new JLabel(" ");
    private final JSpinner capacity = ComicControls.spinner(new SpinnerNumberModel(
            OpenRouterSettings.DEFAULT_CAPACITY, 1, 256, 1));
    private final JSpinner context = ComicControls.spinner(new SpinnerNumberModel(
            OpenRouterSettings.DEFAULT_CONTEXT_TOKENS, 512, 4_194_304, 1024));
    private final JTextField quantizations = ComicControls.textField(24);
    private final JTextField order = ComicControls.textField(24);
    private final JCheckBox fallbacks = ComicControls.checkBox("Other services when the preferred ones fail", true);
    private final DefaultTableModel slots = new DefaultTableModel(COLUMNS, 0) {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == MODEL_COLUMN;
        }
    };
    private final JTable table = new JTable(slots);
    private final JComboBox<String> modelChoice = ComicControls.comboBox();
    private final JLabel status = new JLabel(" ");
    private Map<String, String> modelMap = Collections.emptyMap();
    private List<String> listed = Collections.emptyList();

    OpenRouterSection(ModelProviderSettingsRepository repository,
                      OpenAiCompatibleModelProvider.ConnectionOpener connections, Executor background, Executor ui) {
        this.repository = repository;
        this.connections = connections;
        this.background = background;
        this.ui = ui;
        build();
    }

    private void build() {
        setLayout(new BorderLayout(4, 4));
        setBorder(ComicControls.titledBorder("OpenRouter: research tasks only, many calls at once (embeddings, "
                + "reranker and chat window stay local)"));
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(3, 4, 3, 4);
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        int row = 0;
        JPanel keyRow = new JPanel(new BorderLayout(6, 0));
        keyRow.add(key, BorderLayout.CENTER);
        JButton remove = new ComicButton("Remove stored key");
        remove.addActionListener(event -> removeKey());
        keyRow.add(remove, BorderLayout.EAST);
        row = addRow(form, constraints, row, "OpenRouter key (stored encrypted; empty = keep / environment)",
                keyRow);
        row = addRow(form, constraints, row, " ", keyState);
        row = addRow(form, constraints, row, "Concurrent calls per model on OpenRouter", capacity);
        context.setToolTipText("The context the research tasks plan a call with on OpenRouter (never sent). "
                + "Stored as openrouter.contextTokens; the API's context field does not apply here.");
        row = addRow(form, constraints, row, "Context per OpenRouter model (tokens, planning only)", context);
        quantizations.setToolTipText("e.g. int4 to stay close to Ollama's Q4 files; empty = any. Values: int4, "
                + "int8, fp4, fp6, fp8, fp16, bf16, fp32");
        row = addRow(form, constraints, row, "Only these quantizations (comma-separated, empty = any)",
                quantizations);
        order.setToolTipText("OpenRouter service slugs, tried first in this order, e.g. deepinfra, parasail");
        row = addRow(form, constraints, row, "Preferred services (comma-separated, empty = OpenRouter decides)",
                order);
        addRow(form, constraints, row, " ", fallbacks);

        modelChoice.setEditable(true);
        table.getColumnModel().getColumn(MODEL_COLUMN).setCellEditor(new ModelEditor());
        table.getColumnModel().getColumn(MODEL_COLUMN).setCellRenderer(new TranslationRenderer());
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(520, 150));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton list = new ComicButton("Load models from OpenRouter");
        list.addActionListener(event -> listModels());
        buttons.add(list);
        buttons.add(status);

        add(form, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(buttons, BorderLayout.SOUTH);
        setBorder(BorderFactory.createCompoundBorder(getBorder(), BorderFactory.createEmptyBorder(2, 2, 2, 2)));
    }

    private static int addRow(JPanel form, GridBagConstraints constraints, int row, String label, Component field) {
        constraints.gridx = 0;
        constraints.gridy = row;
        constraints.weightx = 0.0d;
        form.add(new JLabel(label), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1.0d;
        form.add(field, constraints);
        return row + 1;
    }

    /** Shows the stored settings; {@code slotNames} are the tasks of the page, {@code port} their Ollama models. */
    void load(ModelProviderSettings settings, ModelPortSettings port, List<String> slotNames) {
        OpenRouterSettings openRouter = settings.getOpenRouter();
        key.setText("");
        keyState.setText(keyStateText(openRouter.hasStoredKey(), repository.hasOpenRouterKey()));
        capacity.setValue(openRouter.getCapacity());
        context.setValue(openRouter.getContextTokens());
        quantizations.setText(String.join(", ", openRouter.getQuantizations()));
        order.setText(String.join(", ", openRouter.getProviderOrder()));
        fallbacks.setSelected(openRouter.isAllowFallbacks());
        modelMap = openRouter.getModelMap();
        slots.setRowCount(0);
        ModelPortSettings ports = port == null ? ModelPortSettings.defaults() : port;
        for (String slot : slotNames) {
            slots.addRow(new Object[]{slot, ports.resolveModel(slot), openRouter.slotModel(slot)});
        }
    }

    static String keyStateText(boolean stored, boolean available) {
        if (stored) {
            return "A key is stored.";
        }
        return available ? "No key stored; the environment variable " + OpenRouterModels.KEY_ENVIRONMENT_VARIABLE
                + " is used."
                : "No key: store one here or set the environment variable "
                + OpenRouterModels.KEY_ENVIRONMENT_VARIABLE + " (then restart AskAI).";
    }

    /** The section's settings on top of {@code current} (the stored key stays; a typed one is stored apart). */
    OpenRouterSettings settings(OpenRouterSettings current) {
        Map<String, String> models = new LinkedHashMap<String, String>();
        for (int row = 0; row < slots.getRowCount(); row++) {
            models.put(text(slots.getValueAt(row, 0)), text(slots.getValueAt(row, MODEL_COLUMN)));
        }
        return current.withCapacity(((Number) capacity.getValue()).intValue()).withSlotModels(models)
                .withContextTokens(contextTokens())
                .withRouting(OpenRouterSettings.parseList(quantizations.getText()),
                        OpenRouterSettings.parseList(order.getText()), fallbacks.isSelected());
    }

    /** The context entered for OpenRouter (tokens). */
    int contextTokens() {
        return ((Number) context.getValue()).intValue();
    }

    JSpinner contextField() {
        return context;
    }

    /** Calls {@code listener} whenever the OpenRouter context field changes. */
    void onContextChange(Runnable listener) {
        context.addChangeListener(event -> listener.run());
    }

    /** The typed key (the caller clears it); empty = keep the stored one or the environment variable. */
    char[] typedKey() {
        return key.getPassword();
    }

    void stopEditing() {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
    }

    void setFieldsEnabled(boolean enabled) {
        for (Component field : Arrays.<Component>asList(key, capacity, context, quantizations, order, fallbacks, table)) {
            field.setEnabled(enabled);
        }
    }

    private void removeKey() {
        try {
            repository.removeOpenRouterKey();
            key.setText("");
            keyState.setText(keyStateText(false, repository.hasOpenRouterKey()));
            status.setText("The stored OpenRouter key is removed.");
        } catch (IOException failed) {
            status.setText("Could not remove the key: " + failed.getMessage());
        }
    }

    /** Lists OpenRouter's models off the EDT (the list is public; the key goes along when there is one). */
    void listModels() {
        final String url = repository.load().getOpenRouter().getBaseUrl();
        final char[] typed = key.getPassword();
        status.setText("Asking OpenRouter for its models ...");
        background.execute(() -> {
            String message;
            List<String> models = Collections.emptyList();
            try {
                models = OpenAiCompatibleModelProvider.listModels(url,
                        () -> new String(typed).trim().isEmpty() ? repository.openRouterKey() : typed.clone(),
                        connections);
                message = "OpenRouter offers " + models.size() + " models; pick them in the task table.";
            } catch (Exception failed) {
                message = "Models could not be listed: " + failed.getMessage();
            } finally {
                Arrays.fill(typed, '\0');
            }
            final List<String> shown = models;
            final String text = message;
            ui.execute(() -> {
                listed = shown;
                status.setText(text);
            });
        });
    }

    JPasswordField keyField() {
        return key;
    }

    JTable table() {
        return table;
    }

    String keyStateLabel() {
        return keyState.getText();
    }

    /** What an empty model cell runs: the Ollama model translated, a substitute marked as one. */
    static String translatedText(String ollamaModel, Map<String, String> modelMap) {
        if (com.aresstack.askai.localmodels.LocalModelNames.isLocalModelName(ollamaModel)) {
            return "stays local: " + ollamaModel.trim() + " (AskAI's local runtime)";
        }
        OpenRouterModels.Translation translation = OpenRouterModels.translate(ollamaModel, modelMap);
        if (!translation.isFound()) {
            return "none: OpenRouter has no model for " + (ollamaModel == null || ollamaModel.trim().isEmpty()
                    ? "this task" : ollamaModel.trim()) + " (the task is unavailable)";
        }
        switch (translation.getKind()) {
            case SUBSTITUTE:
                return "substitute: " + translation.getOpenRouterId() + " (OpenRouter lacks " + ollamaModel.trim()
                        + ")";
            case SAME_MODEL:
                return "translated: " + translation.getOpenRouterId();
            default:
                return "as given: " + translation.getOpenRouterId();
        }
    }

    private final class ModelEditor extends DefaultCellEditor {
        private static final long serialVersionUID = 1L;

        ModelEditor() {
            super(modelChoice);
        }

        @Override
        public Component getTableCellEditorComponent(JTable table, Object value, boolean selected, int row,
                                                     int column) {
            String current = text(value);
            modelChoice.removeAllItems();
            for (String option : ModelResourcesPanel.slotModelOptions(current, listed,
                    OpenRouterModels.shipped().values())) {
                modelChoice.addItem(option);
            }
            return super.getTableCellEditorComponent(table, current, selected, row, column);
        }

        @Override
        public Object getCellEditorValue() {
            return text(super.getCellEditorValue());
        }
    }

    private final class TranslationRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            String model = text(value);
            boolean inherited = model.isEmpty();
            String shown = inherited ? inheritedText(row) : model;
            Component cell = super.getTableCellRendererComponent(table, shown, selected, focused, row, column);
            if (!selected) {
                java.awt.Color muted = UIManager.getColor("Label.disabledForeground");
                cell.setForeground(inherited && muted != null ? muted : table.getForeground());
            }
            return cell;
        }

        /** An own model of a parent or the default slot wins over the translation, as at call time. */
        private String inheritedText(int row) {
            String slot = text(slots.getValueAt(row, 0));
            Map<String, String> own = new LinkedHashMap<String, String>();
            for (int other = 0; other < slots.getRowCount(); other++) {
                if (other != row) {
                    own.put(text(slots.getValueAt(other, 0)), text(slots.getValueAt(other, MODEL_COLUMN)));
                }
            }
            String inherited = OpenRouterSettings.defaults().withSlotModels(own).ownModel(slot);
            if (!inherited.isEmpty()) {
                return "inherited: " + inherited;
            }
            return translatedText(text(slots.getValueAt(row, OLLAMA_COLUMN)), modelMap);
        }
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}

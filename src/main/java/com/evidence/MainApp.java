package com.evidence;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

import com.evidence.database.Database;
import com.evidence.services.ChangeService;
import com.evidence.services.ChangeService.Proposal;
import com.evidence.services.CustodyService;
import com.evidence.services.CustodyService.CustodyEvent;
import com.evidence.services.CustodyService.IntegrityReport;
import com.evidence.services.EvidenceService;
import com.evidence.services.EvidenceService.EvidenceRecord;
import com.evidence.services.EvidenceService.VerificationResult;
import com.evidence.services.ReportService;
import com.evidence.services.UserService;
import com.evidence.services.UserService.AccountRequest;
import com.evidence.services.UserService.LoginResult;
import com.evidence.services.UserService.ManagedUser;
import com.evidence.services.UserService.User;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

public class MainApp extends javafx.application.Application {
    private final UserService users = new UserService();
    private final EvidenceService evidence = new EvidenceService();
    private final ChangeService changes = new ChangeService();
    private final CustodyService custody = new CustodyService();
    private final ReportService reports = new ReportService();
    private Stage stage;

    @Override public void start(Stage s) {
        stage = s;
        Database.initialize();
        showLogin();
    }

    private void showLogin() {
        boolean first = !users.hasUsers();
        Label title = new Label(first ? "Create administrator" : "Welcome back");
        title.setFont(Font.font("System", 26)); title.setTextFill(Color.WHITE);
        Label subtitle = new Label(first ? "Set up the first account." : "Sign in or request an account.");
        subtitle.setStyle("-fx-text-fill:#b8c4d5;");
        VBox header = header(title, subtitle);
        TextField username = new TextField(); username.setPromptText("Username");
        PasswordField password = new PasswordField(); password.setPromptText("Password");
        PasswordField confirm = new PasswordField(); confirm.setPromptText("Confirm password");
        Label message = hint(first ? "Password: 10+ chars, uppercase, lowercase, number and special symbol."
                : "New accounts require administrator approval before sign-in.");
        VBox form = new VBox(12, field("USERNAME", username), field("PASSWORD", password));
        if (first) form.getChildren().add(field("CONFIRM PASSWORD", confirm));
        Button submit = primary(first ? "Create administrator" : "Sign in");
        Button request = new Button("Request an account"); request.setMaxWidth(Double.MAX_VALUE);
        request.setVisible(!first); request.setManaged(!first);
        form.getChildren().addAll(submit, request, message); card(form);

        submit.setOnAction(e -> {
            char[] p = password.getText().toCharArray();
            try {
                if (first) {
                    if (!password.getText().equals(confirm.getText())) { error(message, "Passwords do not match."); return; }
                    users.createInitialAdministrator(username.getText(), p); showLogin();
                } else {
                    LoginResult result = users.authenticate(username.getText(), p);
                    switch (result.status()) {
                        case SUCCESS -> showDashboard(result.user());
                        case PENDING_APPROVAL -> info(message, "Pending for Approval. Your account is awaiting administrator approval.");
                        case INVALID_USER -> error(message, "Invalid user. Create an account to sign in.");
                        case ACCESS_REVOKED -> error(message, "Access has been revoked or the account was rejected. Contact an administrator.");
                        case INVALID_CREDENTIALS -> error(message, "Incorrect username or password.");
                    }
                }
            } catch (RuntimeException ex) { error(message, ex.getMessage()); }
            finally { java.util.Arrays.fill(p, '\0'); password.clear(); confirm.clear(); }
        });
        request.setOnAction(e -> showRequest());
        root(header, form, 900, 640);
    }

    private void showRequest() {
        Label title = new Label("Request an account"); title.setFont(Font.font("System", 26)); title.setTextFill(Color.WHITE);
        Label subtitle = new Label("An administrator must approve your account and access level.");
        subtitle.setStyle("-fx-text-fill:#b8c4d5;");
        VBox header = header(title, subtitle);
        TextField username = new TextField(); username.setPromptText("Choose username");
        PasswordField password = new PasswordField(); password.setPromptText("Create strong password");
        PasswordField confirm = new PasswordField(); confirm.setPromptText("Confirm password");
        Label message = hint("10+ characters, uppercase, lowercase, number and special symbol.");
        Button submit = primary("Submit account request"), back = new Button("Back to sign in");
        back.setMaxWidth(Double.MAX_VALUE);
        VBox form = new VBox(12, field("USERNAME", username), field("PASSWORD", password),
                field("CONFIRM PASSWORD", confirm), submit, back, message); card(form);
        submit.setOnAction(e -> {
            char[] p = password.getText().toCharArray();
            try {
                if (!password.getText().equals(confirm.getText())) { error(message, "Passwords do not match."); return; }
                users.requestAccount(username.getText(), p);
                message.setStyle("-fx-text-fill:#087f70;");
                message.setText("Request submitted. Sign-in will be available after admin approval.");
                submit.setDisable(true);
            } catch (RuntimeException ex) { error(message, ex.getMessage()); }
            finally { java.util.Arrays.fill(p, '\0'); password.clear(); confirm.clear(); }
        });
        back.setOnAction(e -> showLogin()); root(header, form, 900, 680);
    }

    private void showDashboard(User user) {
        Label title = new Label("Evidence Integrity"); title.setFont(Font.font("System", 30)); title.setTextFill(Color.WHITE);
        Label subtitle = new Label("Signed in as " + user.username() + " • " + user.role());
        subtitle.setStyle("-fx-text-fill:#b8c4d5;");
        VBox header = header(title, subtitle);

        Label dbStatus = hint("DATABASE • SQLite initialized");
        Label sectionTitle = new Label("Evidence overview"); sectionTitle.setFont(Font.font("System", 22));
        Label totalValue = new Label("0"), sealedValue = new Label("0"), availableValue = new Label("0"), shownValue = new Label("0");
        HBox summaryCards = new HBox(12,
                summaryCard("TOTAL EVIDENCE", totalValue, "All registered records"),
                summaryCard("SEALED", sealedValue, "Restricted evidence"),
                summaryCard("NOT SEALED", availableValue, "No sealing restriction"),
                summaryCard("DISPLAYED", shownValue, "Matches current filters"));
        summaryCards.setFillHeight(true);
        Label recordsTitle = new Label("Evidence records"); recordsTitle.setFont(Font.font("System", 20));
        TextField search = new TextField(); search.setPromptText("Search by evidence ID, filename or SHA-256");
        ComboBox<String> statusFilter = new ComboBox<>(FXCollections.observableArrayList("All evidence", "Sealed", "Not sealed"));
        statusFilter.setValue("All evidence");
        Button searchButton = new Button("Apply filters");
        HBox searchRow = new HBox(8, search, statusFilter, searchButton); HBox.setHgrow(search, Priority.ALWAYS);
        TableView<EvidenceRecord> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPrefHeight(260);
        TableColumn<EvidenceRecord, String> idCol = new TableColumn<>("Evidence ID");
        idCol.setCellValueFactory(v -> new javafx.beans.property.SimpleStringProperty(v.getValue().evidenceId()));
        TableColumn<EvidenceRecord, String> nameCol = new TableColumn<>("Filename");
        nameCol.setCellValueFactory(v -> new javafx.beans.property.SimpleStringProperty(v.getValue().filename()));
        TableColumn<EvidenceRecord, String> sizeCol = new TableColumn<>("Size (bytes)");
        sizeCol.setCellValueFactory(v -> new javafx.beans.property.SimpleStringProperty(Long.toString(v.getValue().fileSize())));
        TableColumn<EvidenceRecord, String> hashCol = new TableColumn<>("SHA-256");
        hashCol.setCellValueFactory(v -> new javafx.beans.property.SimpleStringProperty(v.getValue().sha256Hash()));
        TableColumn<EvidenceRecord, String> registeredCol = new TableColumn<>("Registered by");
        registeredCol.setCellValueFactory(v -> new javafx.beans.property.SimpleStringProperty(v.getValue().registeredBy()));
        table.getColumns().addAll(idCol, nameCol, sizeCol, hashCol, registeredCol);

        Label feedback = hint("Register a test file to begin. Use non-sensitive sample files only.");
        Button register = primary("Register evidence file");
        Button verify = new Button("Verify selected evidence");
        Button refresh = new Button("Refresh records");
        Button preview = new Button("Preview contents");
        Button propose = new Button("Propose text change");
        Button reviewChanges = new Button("Review proposed changes");
        Button accountAdmin = new Button("Account management");
        Button custodyButton = new Button("Custody history / verify chain");
        Button reportsButton = new Button("Reports / export");
        Button exportRegister = new Button("Export evidence register (CSV)");
        Button logout = new Button("Sign out");

        boolean canModify = "ADMIN".equals(user.role()) || "INVESTIGATOR".equals(user.role());
        register.setDisable(!canModify);
        verify.setDisable(!canModify);
        propose.setDisable(!canModify);
        preview.setOnAction(e -> {
            EvidenceRecord selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) { error(feedback, "Select an evidence record first."); return; }
            showPreview(selected, user, false);
        });
        propose.setOnAction(e -> {
            EvidenceRecord selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) { error(feedback, "Select an evidence record first."); return; }
            if (!canModify) { error(feedback, "Your role cannot propose changes."); return; }
            showPreview(selected, user, true);
        });
        if (!canModify) feedback.setText("Viewer access: you can search and inspect records but cannot register or verify evidence.");

        Runnable reload = () -> {
            List<EvidenceRecord> allRecords = evidence.searchEvidence("");
            int sealedCount = 0;
            for (EvidenceRecord r : allRecords) if (custody.isSealed(r.evidenceId())) sealedCount++;
            totalValue.setText(Integer.toString(allRecords.size()));
            sealedValue.setText(Integer.toString(sealedCount));
            availableValue.setText(Integer.toString(allRecords.size() - sealedCount));
            String query = search.getText() == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
            String filter = statusFilter.getValue();
            List<EvidenceRecord> filtered = new java.util.ArrayList<>();
            for (EvidenceRecord r : allRecords) {
                boolean matchesText = query.isEmpty() || r.evidenceId().toLowerCase(Locale.ROOT).contains(query)
                        || r.filename().toLowerCase(Locale.ROOT).contains(query)
                        || r.sha256Hash().toLowerCase(Locale.ROOT).contains(query);
                boolean sealed = custody.isSealed(r.evidenceId());
                boolean matchesStatus = "All evidence".equals(filter)
                        || ("Sealed".equals(filter) && sealed) || ("Not sealed".equals(filter) && !sealed);
                if (matchesText && matchesStatus) filtered.add(r);
            }
            table.setItems(FXCollections.observableArrayList(filtered));
            shownValue.setText(Integer.toString(filtered.size()));
        };
        reload.run();
        searchButton.setOnAction(e -> reload.run());
        search.setOnAction(e -> reload.run());
        statusFilter.setOnAction(e -> reload.run());
        refresh.setOnAction(e -> reload.run());

        register.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select a file to register as evidence");
            File selected = chooser.showOpenDialog(stage);
            if (selected == null) return;
            TextInputDialog descriptionDialog = new TextInputDialog();
            descriptionDialog.setTitle("Evidence description");
            descriptionDialog.setHeaderText("Add a short description (optional)");
            descriptionDialog.setContentText("Description:");
            String description = descriptionDialog.showAndWait().orElse("");
            try {
                EvidenceRecord record = evidence.registerEvidence(selected.toPath(), description, user.id());
                feedback.setStyle("-fx-text-fill:#087f70;-fx-font-size:12px;");
                feedback.setText("Registered " + record.evidenceId() + " • SHA-256: " + record.sha256Hash());
                reload.run();
                showEvidenceDetails(record);
            } catch (RuntimeException ex) { error(feedback, ex.getMessage()); }
        });

        verify.setOnAction(e -> {
            EvidenceRecord selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) { error(feedback, "Select an evidence record first."); return; }
            try {
                VerificationResult result = evidence.verifyEvidence(selected.evidenceId(), user.id());
                Alert alert = new Alert(result.result().equals("PASS") ? Alert.AlertType.INFORMATION : Alert.AlertType.WARNING);
                alert.setTitle("Evidence integrity verification");
                alert.setHeaderText(result.evidenceId() + " — " + result.result());
                alert.setContentText(result.details() + "\n\nBaseline SHA-256:\n" + result.baselineHash()
                        + "\n\nCurrent SHA-256:\n" + result.currentHash());
                alert.getDialogPane().setMinWidth(650);
                alert.showAndWait();
                feedback.setText("Last verification: " + result.evidenceId() + " • " + result.result());
                reload.run();
            } catch (RuntimeException ex) { error(feedback, ex.getMessage()); }
        });

        table.setRowFactory(tv -> {
            TableRow<EvidenceRecord> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) showEvidenceDetails(row.getItem());
            });
            return row;
        });

        accountAdmin.setVisible("ADMIN".equals(user.role()));
        accountAdmin.setManaged("ADMIN".equals(user.role()));
        reviewChanges.setVisible("ADMIN".equals(user.role()));
        reviewChanges.setManaged("ADMIN".equals(user.role()));
        reviewChanges.setOnAction(e -> showChangeReview(user));
        accountAdmin.setOnAction(e -> showAccountManagement(user));
        custodyButton.setOnAction(e -> {
            EvidenceRecord selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) { error(feedback, "Select an evidence record first."); return; }
            showCustody(selected, user);
        });
        reportsButton.setOnAction(e -> {
            EvidenceRecord selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) { error(feedback, "Select an evidence record first."); return; }
            if (!custody.canOpen(selected.evidenceId(), user.role(), user.id())) {
                error(feedback, "You are not authorized to access reports for this sealed evidence."); return;
            }
            showReports(selected, user);
        });
        exportRegister.setVisible("ADMIN".equals(user.role()));
        exportRegister.setManaged("ADMIN".equals(user.role()));
        exportRegister.setOnAction(e -> exportEvidenceRegister());
        logout.setOnAction(e -> showLogin());

        HBox actions = new HBox(8, register, verify, preview, propose, refresh, custodyButton, reportsButton);
        actions.setAlignment(Pos.CENTER_LEFT);
        HBox adminActions = new HBox(8, reviewChanges, accountAdmin, exportRegister, logout);
        VBox content = new VBox(12, dbStatus, sectionTitle, summaryCards, recordsTitle, searchRow, table, actions, feedback,
                new Separator(), adminActions);
        content.setPadding(new Insets(22)); content.setMaxWidth(1150);
        content.setStyle("-fx-background-color:white;-fx-background-radius:12;");
        root(header, content, 1280, 900);
    }

    private VBox summaryCard(String title, Label value, String description) {
        Label heading = new Label(title);
        heading.setStyle("-fx-text-fill:#64748b;-fx-font-size:10px;-fx-font-weight:bold;");
        value.setFont(Font.font("System", 26));
        value.setStyle("-fx-text-fill:#111d2e;-fx-font-weight:bold;");
        Label detail = new Label(description);
        detail.setStyle("-fx-text-fill:#64748b;-fx-font-size:11px;");
        VBox card = new VBox(6, heading, value, detail);
        card.setPadding(new Insets(14));
        card.setMinWidth(180);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setStyle("-fx-background-color:#f3f6fa;-fx-background-radius:10;");
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    private void showPreview(EvidenceRecord record, User user, boolean editMode) {
        if (!custody.canOpen(record.evidenceId(), user.role(), user.id())) {
            new Alert(Alert.AlertType.WARNING, custody.isSealed(record.evidenceId())
                    ? "This evidence is sealed. Viewers cannot access sealed evidence; an administrator must explicitly grant investigator access."
                    : "You do not have permission to open this evidence.").showAndWait();
            return;
        }
        TextInputDialog purposeDialog = new TextInputDialog();
        purposeDialog.setTitle("Evidence access purpose");
        purposeDialog.setHeaderText("Why are you opening " + record.filename() + "?");
        purposeDialog.setContentText("Purpose (required):");
        var purposeAnswer = purposeDialog.showAndWait();
        if (purposeAnswer.isEmpty() || purposeAnswer.get().isBlank()) {
            new Alert(Alert.AlertType.INFORMATION, "Evidence was not opened because a purpose is required.").showAndWait();
            return;
        }
        String accessPurpose = purposeAnswer.get().trim();
        try {
            custody.record(record.evidenceId(), "ACCESSED", user.username(), user.username(), accessPurpose,
                    editMode ? "Opened for proposed edit" : "Opened for viewing", user.id());
            showPreviewContent(record, user, editMode, accessPurpose);
        } catch (Exception ex) {
            new Alert(Alert.AlertType.ERROR, "Could not record evidence access: " + ex.getMessage()).showAndWait();
        }
    }

    private void showPreviewContent(EvidenceRecord record, User user, boolean editMode, String accessPurpose) {
        boolean opened = false;
        try {
            Path path = changes.visiblePath(record);
            if (!Files.isRegularFile(path)) throw new IllegalStateException("The approved evidence file is missing.");
            String lower = record.filename().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".gif")) {
                if (editMode) { info(new Label(), ""); }
                Image image = new Image(path.toUri().toString(), 900, 650, true, true, true);
                ImageView view = new ImageView(image); view.setPreserveRatio(true); view.setFitWidth(850); view.setFitHeight(600);
                Alert alert = new Alert(Alert.AlertType.INFORMATION); alert.setTitle("Evidence preview");
                alert.setHeaderText(record.evidenceId() + " • " + record.filename()); alert.getDialogPane().setContent(view);
                alert.getDialogPane().setMinWidth(900); alert.showAndWait(); finishEvidenceViewing(record, user, accessPurpose); return;
            }
            if (isOfficeOrPdf(lower)) {
                showStructuredDocumentPreview(record, user, path, lower, editMode, accessPurpose);
                finishEvidenceViewing(record, user, accessPurpose);
                return;
            }
            if (!isTextFile(lower)) {
                Alert alert = new Alert(Alert.AlertType.INFORMATION);
                alert.setTitle("Preview not available"); alert.setHeaderText(record.filename());
                alert.setContentText("In-app preview and text editing are supported for common text files and image preview for PNG/JPG/GIF. Other binary formats are not modified in this phase. You can still verify their integrity."); alert.showAndWait(); finishEvidenceViewing(record, user, accessPurpose); return;
            }
            if (Files.size(path) > 2 * 1024 * 1024) throw new IllegalArgumentException("Text preview is limited to 2 MB to keep the application responsive.");
            String original = Files.readString(path);
            Dialog<ButtonType> dialog = new Dialog<>(); dialog.setTitle(editMode ? "Propose a change" : "Evidence content preview");
            dialog.setHeaderText(record.evidenceId() + " • " + record.filename() + (editMode ? " — edits remain pending until admin approval" : " — approved version"));
            TextArea content = new TextArea(original); content.setWrapText(false); content.setEditable(editMode);
            content.setPrefColumnCount(90); content.setPrefRowCount(28);
            VBox body = new VBox(10, content); body.setPadding(new Insets(8));
            TextField note = new TextField(); note.setPromptText("Describe why this change is needed (required)");
            if (editMode) body.getChildren().addAll(new Label("Change note"), note);
            dialog.getDialogPane().setContent(body); dialog.getDialogPane().setMinWidth(900);
            ButtonType close = new ButtonType(editMode ? "Submit proposal" : "Close", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().setAll(close, ButtonType.CANCEL);
            dialog.setResultConverter(b -> b == close ? close : null);
            var result = dialog.showAndWait();
            if (editMode && result.isPresent() && result.get() == close) {
                if (content.getText().equals(original)) throw new IllegalArgumentException("No content changes were made.");
                changes.submit(record, content.getText(), note.getText(), user.id());
                new Alert(Alert.AlertType.INFORMATION, "Change proposal submitted. Other users continue to see the currently approved version until an administrator approves this proposal.").showAndWait();
            }
            finishEvidenceViewing(record, user, accessPurpose);
        } catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not open evidence: " + ex.getMessage()).showAndWait(); }
    }

    private boolean isOfficeOrPdf(String lower) {
        return lower.endsWith(".docx") || lower.endsWith(".pptx") || lower.endsWith(".xlsx") || lower.endsWith(".pdf");
    }

    private void showStructuredDocumentPreview(EvidenceRecord record, User user, Path path, String lower,
                                               boolean editMode, String accessPurpose) throws Exception {
        String previewText;
        if (lower.endsWith(".docx")) {
            StringBuilder out = new StringBuilder("WORD DOCUMENT PREVIEW\n\n");
            try (XWPFDocument doc = new XWPFDocument(Files.newInputStream(path))) {
                for (XWPFParagraph paragraph : doc.getParagraphs()) out.append(paragraph.getText()).append("\n\n");
                out.append("\n[Preview extracts paragraph text. Complex layout, images, headers and tracked changes may not be represented.]\n");
            }
            previewText = out.toString();
        } else if (lower.endsWith(".pptx")) {
            StringBuilder out = new StringBuilder("POWERPOINT SLIDE PREVIEW\n\n");
            try (XMLSlideShow deck = new XMLSlideShow(Files.newInputStream(path))) {
                int n = 1;
                for (XSLFSlide slide : deck.getSlides()) {
                    out.append("========== SLIDE ").append(n++).append(" ==========\n");
                    for (XSLFShape shape : slide.getShapes()) if (shape instanceof XSLFTextShape textShape) out.append(textShape.getText()).append("\n");
                    out.append("\n");
                }
                out.append("\n[Preview extracts slide text. Animations, exact layout, charts and embedded media may not be represented.]\n");
            }
            previewText = out.toString();
        } else if (lower.endsWith(".xlsx")) {
            StringBuilder out = new StringBuilder("EXCEL WORKBOOK PREVIEW\n\n");
            try (Workbook workbook = new XSSFWorkbook(Files.newInputStream(path))) {
                DataFormatter formatter = new DataFormatter();
                for (Sheet sheet : workbook) {
                    out.append("========== SHEET: ").append(sheet.getSheetName()).append(" ==========\n");
                    int first = sheet.getFirstRowNum(), last = Math.min(sheet.getLastRowNum(), first + 199);
                    for (int r = first; r <= last; r++) {
                        Row row = sheet.getRow(r); if (row == null) { out.append("\n"); continue; }
                        int maxCol = Math.min(Math.max(0, row.getLastCellNum()), 30);
                        for (int c = 0; c < maxCol; c++) {
                            if (c > 0) out.append(" | ");
                            org.apache.poi.ss.usermodel.Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                            if (cell != null) out.append(formatter.formatCellValue(cell));
                        }
                        out.append("\n");
                    }
                    if (sheet.getLastRowNum() > last) out.append("\n[Preview limited to first 200 rows per sheet.]\n");
                    out.append("\n");
                }
                out.append("\n[Preview displays formatted cell values. Charts, formatting, formulas and macros are not editable here.]\n");
            }
            previewText = out.toString();
        } else {
            try (PDDocument pdf = Loader.loadPDF(path.toFile())) {
                PDFTextStripper stripper = new PDFTextStripper();
                previewText = "PDF PREVIEW — " + pdf.getNumberOfPages() + " page(s)\n\n" + stripper.getText(pdf)
                        + "\n\n[Text extraction may not preserve page layout, scanned-page content, or annotations. Use an external PDF viewer for visual review.]";
            }
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(editMode ? "Propose document change" : "Document preview");
        dialog.setHeaderText(record.evidenceId() + " • " + record.filename()
                + (editMode ? " — edit a separate working copy; approval is required" : " — approved version"));
        TextArea text = new TextArea(previewText); text.setEditable(false); text.setWrapText(false);
        text.setPrefColumnCount(100); text.setPrefRowCount(30);
        VBox body = new VBox(10, new Label("Extracted preview (read-only)"), text);
        body.setPadding(new Insets(8));
        Label noteLabel = new Label("Change reason (required for proposals)");
        TextField note = new TextField(); note.setPromptText("Explain why this document needs to change");
        Button openWorking = new Button("Open working copy in external editor");
        if (editMode) body.getChildren().addAll(noteLabel, note, openWorking);
        dialog.getDialogPane().setContent(body); dialog.getDialogPane().setMinWidth(950); dialog.getDialogPane().setMinHeight(650);
        ButtonType close = new ButtonType(editMode ? "Choose edited file and submit proposal" : "Close preview", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(close, ButtonType.CANCEL);
        dialog.setResultConverter(b -> b == close ? close : null);

        final Path[] workingCopy = new Path[1];
        openWorking.setOnAction(event -> {
            try {
                Path dir = Path.of("data", "working-copies"); Files.createDirectories(dir);
                Path copy = dir.resolve(record.evidenceId() + "-working-" + System.currentTimeMillis() + extensionFor(record.filename()));
                Files.copy(path, copy);
                if (!Desktop.isDesktopSupported()) throw new IllegalStateException("No desktop integration is available. Install LibreOffice or another compatible editor.");
                Desktop.getDesktop().open(copy.toFile());
                workingCopy[0] = copy;
                new Alert(Alert.AlertType.INFORMATION, "A separate working copy has been opened. Edit and save that copy in your office/PDF application, close the editor, then return here and choose the edited file to submit it for administrator approval. The protected evidence has not been changed.").showAndWait();
            } catch (Exception ex) {
                new Alert(Alert.AlertType.ERROR, "Could not open a working copy: " + ex.getMessage() + "\nInstall LibreOffice or a compatible application if needed.").showAndWait();
            }
        });
        var result = dialog.showAndWait();
        if (editMode && result.isPresent() && result.get() == close) {
            if (note.getText().isBlank()) throw new IllegalArgumentException("A change reason is required.");
            FileChooser chooser = new FileChooser(); chooser.setTitle("Select the edited working copy");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Expected format (*" + extensionFor(record.filename()) + ")", "*" + extensionFor(record.filename())));
            File selected = chooser.showOpenDialog(stage);
            if (selected == null) return;
            String expectedExt = extensionFor(record.filename());
            if (!selected.getName().toLowerCase(Locale.ROOT).endsWith(expectedExt.toLowerCase(Locale.ROOT)))
                throw new IllegalArgumentException("Select an edited file with the same file extension: " + expectedExt);
            changes.submitFile(record, selected.toPath(), note.getText(), user.id());
            new Alert(Alert.AlertType.INFORMATION, "Document change proposal submitted. The current approved version remains visible until an administrator approves it.").showAndWait();
        }
    }

    private String extensionFor(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(dot) : ".bin";
    }

    private void finishEvidenceViewing(EvidenceRecord record, User user, String purpose) {
        ChoiceDialog<String> eventDialog = new ChoiceDialog<>("ACCESSED", "ACCESSED", "RECEIVED", "TRANSFERRED");
        eventDialog.setTitle("Record evidence handling event");
        eventDialog.setHeaderText("You have closed the evidence. Select the event to record.");
        eventDialog.setContentText("Event type:");
        var eventChoice = eventDialog.showAndWait();
        if (eventChoice.isEmpty()) return;
        String type = eventChoice.get();
        String from = user.username();
        String to = "";
        if ("TRANSFERRED".equals(type) || "RECEIVED".equals(type)) {
            TextInputDialog person = new TextInputDialog();
            person.setTitle("Custody handler");
            person.setHeaderText("Enter the other handler's username (required for this event).");
            person.setContentText("Other handler:");
            var answer = person.showAndWait();
            if (answer.isEmpty() || answer.get().isBlank()) {
                new Alert(Alert.AlertType.WARNING, "The custody event was not recorded because the other handler is required.").showAndWait();
                return;
            }
            if ("TRANSFERRED".equals(type)) to = answer.get().trim(); else { from = answer.get().trim(); to = user.username(); }
        }
        try {
            custody.record(record.evidenceId(), type, from, to, purpose,
                    "Automatically recorded after evidence viewing; selected by user at close", user.id());
            new Alert(Alert.AlertType.INFORMATION, "Custody event recorded: " + type + ".").showAndWait();
        } catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not record custody event: " + ex.getMessage()).showAndWait(); }
    }

    private boolean isTextFile(String lower) {
        return lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".csv") || lower.endsWith(".json")
                || lower.endsWith(".xml") || lower.endsWith(".log") || lower.endsWith(".java") || lower.endsWith(".html")
                || lower.endsWith(".css") || lower.endsWith(".properties") || lower.endsWith(".yml") || lower.endsWith(".yaml");
    }

    private void showChangeReview(User admin) {
        Label title = new Label("Change proposal review"); title.setFont(Font.font("System", 26)); title.setTextFill(Color.WHITE);
        VBox header = header(title, new Label("Review proposed content before it becomes the current approved version."));
        VBox content = new VBox(12); content.setPadding(new Insets(22)); content.setMaxWidth(1100);
        content.setStyle("-fx-background-color:white;-fx-background-radius:12;");
        List<Proposal> pending = changes.pending();
        if (pending.isEmpty()) content.getChildren().add(new Label("No pending change proposals."));
        for (Proposal p : pending) content.getChildren().add(proposalRow(p, admin));
        Button back = new Button("Back to evidence"); back.setOnAction(e -> showDashboard(admin)); content.getChildren().add(back);
        ScrollPane scroll = new ScrollPane(content); scroll.setFitToWidth(true);
        VBox wrapper = new VBox(scroll); wrapper.setPadding(new Insets(22)); wrapper.setMaxWidth(1150);
        root(header, wrapper, 1200, 820);
    }

    private HBox proposalRow(Proposal p, User admin) {
        Label details = new Label(p.evidenceId() + " • " + p.filename() + "\nBy: " + p.submittedBy() + " • " + p.submittedAt()
                + "\nNote: " + p.changeNote() + "\nProposed SHA-256: " + p.proposedHash());
        details.setWrapText(true); details.setMinWidth(600); details.setMaxWidth(700);
        Button compare = new Button("Compare content"), approve = new Button("Approve"), reject = new Button("Reject");
        Label feedback = new Label();
        compare.setOnAction(e -> {
            try {
                EvidenceRecord record = evidence.searchEvidence(p.evidenceId()).stream().filter(r -> r.evidenceId().equals(p.evidenceId())).findFirst().orElseThrow();
                Path current = changes.visiblePath(record); Path proposedPath = Path.of(p.proposalPath());
                String lower = p.filename().toLowerCase(Locale.ROOT);
                if (lower.endsWith(".docx") || lower.endsWith(".pptx") || lower.endsWith(".xlsx") || lower.endsWith(".pdf")) {
                    TextArea summary = new TextArea("This is a binary document proposal; a line-by-line byte comparison would be misleading.\n\nCURRENT APPROVED SHA-256: " + p.baseHash()
                            + "\nPROPOSED SHA-256: " + p.proposedHash() + "\n\nOpen the current approved file and the proposed file in compatible applications to review their contents before deciding.");
                    summary.setEditable(false); summary.setWrapText(true);
                    Button openCurrent = new Button("Open current approved file"), openProposed = new Button("Open proposed file");
                    openCurrent.setOnAction(ev -> openExternal(current)); openProposed.setOnAction(ev -> openExternal(proposedPath));
                    VBox pair = new VBox(10, summary, new HBox(8, openCurrent, openProposed));
                    Dialog<ButtonType> d = new Dialog<>(); d.setTitle("Review document proposal"); d.setHeaderText(p.evidenceId()+" • submitted by "+p.submittedBy());
                    d.getDialogPane().setContent(pair); d.getDialogPane().setMinWidth(750); d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE); d.showAndWait();
                } else {
                    String currentText = Files.readString(current); String proposedText = Files.readString(proposedPath);
                    TextArea left = new TextArea(currentText), right = new TextArea(proposedText); left.setEditable(false); right.setEditable(false);
                    left.setWrapText(false); right.setWrapText(false); left.setPrefRowCount(25); right.setPrefRowCount(25);
                    VBox leftBox = new VBox(5, new Label("CURRENT APPROVED VERSION"), left); VBox rightBox = new VBox(5, new Label("PROPOSED VERSION"), right);
                    HBox pair = new HBox(10,leftBox,rightBox); HBox.setHgrow(leftBox,Priority.ALWAYS); HBox.setHgrow(rightBox,Priority.ALWAYS);
                    Dialog<ButtonType> d = new Dialog<>(); d.setTitle("Compare proposal"); d.setHeaderText(p.evidenceId()+" • submitted by "+p.submittedBy());
                    d.getDialogPane().setContent(pair); d.getDialogPane().setMinWidth(1050); d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE); d.showAndWait();
                }
            } catch(Exception ex) { feedback.setText(ex.getMessage()); }
        });
        approve.setOnAction(e -> reviewProposal(p, admin, true, feedback));
        reject.setOnAction(e -> reviewProposal(p, admin, false, feedback));
        VBox buttons = new VBox(6,compare,approve,reject); buttons.setAlignment(Pos.CENTER);
        HBox row = new HBox(12,details,buttons,feedback); row.setAlignment(Pos.CENTER_LEFT); row.setPadding(new Insets(10,0,10,0));
        row.setStyle("-fx-border-color:transparent transparent #dbe3ec transparent;"); return row;
    }

    private void openExternal(Path path) {
        try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(path.toFile()); else throw new IllegalStateException("Desktop integration is unavailable."); }
        catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not open file: " + ex.getMessage()).showAndWait(); }
    }

    private void reviewProposal(Proposal p, User admin, boolean approve, Label feedback) {
        TextInputDialog note = new TextInputDialog(approve ? "Reviewed and approved" : "Not approved");
        note.setTitle(approve ? "Approve proposal" : "Reject proposal"); note.setHeaderText((approve ? "Approve" : "Reject") + " change for " + p.evidenceId());
        note.setContentText("Review note:");
        note.showAndWait().ifPresent(value -> {
            try { changes.review(p.id(), admin.id(), approve, value); showChangeReview(admin); }
            catch(RuntimeException ex) { feedback.setText(ex.getMessage()); }
        });
    }

    private void showReports(EvidenceRecord record, User user) {
        List<String> choices = new java.util.ArrayList<>(List.of("Evidence report (PDF)", "Integrity report (PDF)", "Custody history (CSV)"));
        ChoiceDialog<String> dialog = new ChoiceDialog<>(choices.get(0), choices);
        dialog.setTitle("Evidence reports");
        dialog.setHeaderText("Choose a report for " + record.evidenceId());
        dialog.setContentText("Report type:");
        dialog.showAndWait().ifPresent(choice -> {
            FileChooser chooser = new FileChooser();
            if (choice.endsWith("CSV)")) {
                chooser.setTitle("Export custody history"); chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
                chooser.setInitialFileName(record.evidenceId() + "_custody.csv");
            } else {
                chooser.setTitle("Save PDF report"); chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF files", "*.pdf"));
                chooser.setInitialFileName(record.evidenceId() + (choice.startsWith("Integrity") ? "_integrity_report.pdf" : "_evidence_report.pdf"));
            }
            File file = chooser.showSaveDialog(stage); if (file == null) return;
            try {
                Path output = file.toPath();
                if (choice.startsWith("Evidence report")) reports.exportEvidenceReportPdf(record, output);
                else if (choice.startsWith("Integrity report")) reports.exportIntegrityReportPdf(record, output);
                else reports.exportCustodyCsv(record, output);
                new Alert(Alert.AlertType.INFORMATION, "Report saved successfully:\n" + output.toAbsolutePath()).showAndWait();
            } catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not generate report: " + ex.getMessage()).showAndWait(); }
        });
    }

    private void exportEvidenceRegister() {
        FileChooser chooser = new FileChooser(); chooser.setTitle("Export full evidence register");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        chooser.setInitialFileName("evidence_register.csv");
        File file = chooser.showSaveDialog(stage); if (file == null) return;
        try { reports.exportEvidenceRegisterCsv(file.toPath()); new Alert(Alert.AlertType.INFORMATION, "Evidence register exported to:\n" + file.toPath().toAbsolutePath()).showAndWait(); }
        catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Could not export evidence register: " + ex.getMessage()).showAndWait(); }
    }

    private void showCustody(EvidenceRecord record, User user) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Chain of custody");
        dialog.setHeaderText(record.evidenceId() + " • " + record.filename());
        ButtonType recordEvent = new ButtonType("Record custody event", ButtonBar.ButtonData.OK_DONE);
        ButtonType history = new ButtonType("View history", ButtonBar.ButtonData.OTHER);
        ButtonType verifyChain = new ButtonType("Verify custody chain", ButtonBar.ButtonData.OTHER);
        ButtonType manageSeal = new ButtonType("Seal / investigator access (admin)", ButtonBar.ButtonData.OTHER);
        if ("ADMIN".equals(user.role())) dialog.getDialogPane().getButtonTypes().setAll(recordEvent, history, verifyChain, manageSeal, ButtonType.CANCEL);
        else dialog.getDialogPane().getButtonTypes().setAll(recordEvent, history, verifyChain, ButtonType.CANCEL);
        dialog.showAndWait().ifPresent(choice -> {
            try {
                if (choice == recordEvent) {
                    if (!("ADMIN".equals(user.role()) || "INVESTIGATOR".equals(user.role()))) {
                        new Alert(Alert.AlertType.WARNING, "Viewer accounts cannot record custody events.").showAndWait(); return;
                    }
                    ChoiceDialog<String> type = new ChoiceDialog<>("ACCESSED", "RECEIVED", "TRANSFERRED", "ACCESSED", "OTHER");
                    type.setTitle("Custody event"); type.setHeaderText("Select event type");
                    var selectedType = type.showAndWait(); if (selectedType.isEmpty()) return;
                    if ("SEALED".equals(selectedType.get())) {
                        new Alert(Alert.AlertType.WARNING, "Only an administrator can seal evidence. Use the administrator-only seal/access controls.").showAndWait();
                        return;
                    }
                    TextInputDialog from = new TextInputDialog(user.username()); from.setTitle("Custody event"); from.setHeaderText("From / current handler (optional)");
                    var fromValue = from.showAndWait(); if (fromValue.isEmpty()) return;
                    TextInputDialog to = new TextInputDialog(); to.setTitle("Custody event"); to.setHeaderText("To / receiving handler (optional)");
                    var toValue = to.showAndWait(); if (toValue.isEmpty()) return;
                    TextInputDialog purpose = new TextInputDialog(); purpose.setTitle("Custody event"); purpose.setHeaderText("Purpose (required)");
                    var purposeValue = purpose.showAndWait(); if (purposeValue.isEmpty()) return;
                    TextInputDialog remarks = new TextInputDialog(); remarks.setTitle("Custody event"); remarks.setHeaderText("Remarks (optional)");
                    var remarksValue = remarks.showAndWait(); if (remarksValue.isEmpty()) return;
                    custody.record(record.evidenceId(), selectedType.get(), fromValue.get(), toValue.get(), purposeValue.get(), remarksValue.get(), user.id());
                    new Alert(Alert.AlertType.INFORMATION, "Custody event recorded and linked to the custody hash chain.").showAndWait();
                } else if (choice == history) {
                    List<CustodyEvent> events = custody.history(record.evidenceId());
                    StringBuilder text = new StringBuilder();
                    if (events.isEmpty()) text.append("No custody events recorded yet.");
                    for (CustodyEvent event : events) {
                        text.append("#").append(event.id()).append(" • ").append(event.eventType()).append(" • ").append(event.eventTime()).append("\n")
                            .append("From: ").append(event.fromUser() == null ? "—" : event.fromUser()).append("  To: ").append(event.toUser() == null ? "—" : event.toUser()).append("\n")
                            .append("Purpose: ").append(event.purpose()).append("\nRemarks: ").append(event.remarks() == null ? "—" : event.remarks()).append("\n")
                            .append("Previous hash: ").append(event.previousHash() == null ? "legacy / not linked" : event.previousHash()).append("\nEvent hash: ").append(event.eventHash() == null ? "legacy / not linked" : event.eventHash()).append("\n\n");
                    }
                    TextArea area = new TextArea(text.toString()); area.setEditable(false); area.setWrapText(true); area.setPrefColumnCount(100); area.setPrefRowCount(28);
                    Alert a = new Alert(Alert.AlertType.INFORMATION); a.setTitle("Custody history"); a.setHeaderText(record.evidenceId()); a.getDialogPane().setContent(area); a.getDialogPane().setMinWidth(850); a.showAndWait();
                } else if (choice == manageSeal) {
                    if (!"ADMIN".equals(user.role())) return;
                    if (!custody.isSealed(record.evidenceId())) {
                        Alert sealConfirm = new Alert(Alert.AlertType.CONFIRMATION,
                                "Seal this evidence now? Viewers will lose access, and investigators require explicit admin permission.",
                                ButtonType.CANCEL, ButtonType.OK);
                        sealConfirm.setHeaderText("Seal evidence");
                        if (sealConfirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                            custody.setSealed(record.evidenceId(), true);
                            custody.record(record.evidenceId(), "SEALED", user.username(), "", "Administrator sealed evidence",
                                    "Access restricted pending explicit investigator grant", user.id());
                            new Alert(Alert.AlertType.INFORMATION, "Evidence sealed. Investigator access is currently denied.").showAndWait();
                        }
                    } else {
                        ChoiceDialog<String> grant = new ChoiceDialog<>("Grant access to an investigator", "Grant access to an investigator", "Revoke an investigator's access", "Unseal evidence");
                        grant.setTitle("Sealed evidence access"); grant.setHeaderText("Current evidence is sealed.");
                        var action = grant.showAndWait();
                        if (action.isPresent()) {
                            if ("Unseal evidence".equals(action.get())) {
                                custody.setSealed(record.evidenceId(), false);
                                new Alert(Alert.AlertType.INFORMATION, "Evidence unsealed; normal role-based access restored.").showAndWait();
                            } else {
                                var investigators = users.activeUsers().stream().filter(m -> "INVESTIGATOR".equals(m.role())).toList();
                                if (investigators.isEmpty()) { new Alert(Alert.AlertType.INFORMATION, "There are no active investigator accounts to grant access to.").showAndWait(); }
                                else {
                                    List<String> choices = investigators.stream().map(m -> m.username() + " (ID " + m.id() + ")").toList();
                                    ChoiceDialog<String> person = new ChoiceDialog<>(choices.get(0), choices);
                                    person.setTitle("Choose investigator"); person.setHeaderText("Select one investigator for this evidence.");
                                    var selected = person.showAndWait();
                                    if (selected.isPresent()) {
                                        int selectedId = investigators.get(choices.indexOf(selected.get())).id();
                                        boolean doGrant = "Grant access to an investigator".equals(action.get());
                                        custody.grantInvestigatorAccess(record.evidenceId(), selectedId, user.id(), doGrant);
                                        new Alert(Alert.AlertType.INFORMATION, (doGrant ? "Access granted to " : "Access revoked for ") + selected.get() + ".").showAndWait();
                                    }
                                }
                            }
                        }
                    }
                } else if (choice == verifyChain) {
                    IntegrityReport report = custody.verifyChain();
                    Alert a = new Alert(report.valid() ? Alert.AlertType.INFORMATION : Alert.AlertType.ERROR);
                    a.setTitle("Custody chain integrity"); a.setHeaderText(report.valid() ? "Chain verification passed" : "Potential tampering detected");
                    a.setContentText(report.details() + "\n\nNote: this checks the hash-linked custody events stored in this database; it does not protect against an attacker who can rewrite the database and recompute the entire chain."); a.showAndWait();
                }
            } catch (Exception ex) { new Alert(Alert.AlertType.ERROR, "Custody operation failed: " + ex.getMessage()).showAndWait(); }
        });
    }

    private void showEvidenceDetails(EvidenceRecord r) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Evidence record details");
        alert.setHeaderText(r.evidenceId() + " • " + r.filename());
        alert.setContentText("Status: " + r.status() + "\nRegistered: " + r.registeredAt()
                + "\nRegistered by: " + r.registeredBy()
                + "\nDescription: " + r.description()
                + "\nFile size: " + r.fileSize() + " bytes"
                + "\nOriginal path: " + r.originalPath()
                + "\n\nSHA-256:\n" + r.sha256Hash());
        alert.getDialogPane().setMinWidth(700);
        alert.showAndWait();
    }

    private void showAccountManagement(User user) {
        Label title = new Label("Account management"); title.setFont(Font.font("System", 26)); title.setTextFill(Color.WHITE);
        VBox header = header(title, new Label("Approve requests and manage access."));
        VBox content = new VBox(12); content.setPadding(new Insets(22)); content.setMaxWidth(1000);
        content.setStyle("-fx-background-color:white;-fx-background-radius:12;");
        Label pendingTitle = new Label("Pending account requests"); pendingTitle.setFont(Font.font("System", 16));
        content.getChildren().add(pendingTitle);
        var pending = users.pendingRequests();
        if (pending.isEmpty()) content.getChildren().add(new Label("No pending requests."));
        for (AccountRequest r : pending) content.getChildren().add(requestRow(r, user));
        content.getChildren().addAll(new Separator(), new Label("Active accounts • revoke access"));
        var active = users.activeUsers();
        if (active.isEmpty()) content.getChildren().add(new Label("No active accounts."));
        for (ManagedUser managed : active) content.getChildren().add(activeUserRow(managed, user));
        Button back = new Button("Back to evidence");
        back.setOnAction(e -> showDashboard(user));
        content.getChildren().add(back);
        root(header, content, 1100, Math.min(850, 600 + (pending.size() + active.size()) * 45));
    }

    private HBox requestRow(AccountRequest r, User admin) {
        Label who = new Label(r.username() + " • " + r.createdAt()); who.setMinWidth(170);
        ComboBox<String> role = new ComboBox<>(); role.getItems().addAll("VIEWER", "INVESTIGATOR", "ADMIN"); role.setValue("VIEWER");
        Button approve = new Button("Approve"), reject = new Button("Reject"); Label feedback = new Label();
        approve.setOnAction(e -> { try { users.approve(r.id(), role.getValue(), admin.id()); showAccountManagement(admin); }
            catch (RuntimeException ex) { feedback.setText(ex.getMessage()); } });
        reject.setOnAction(e -> { try { users.reject(r.id(), admin.id()); showAccountManagement(admin); }
            catch (RuntimeException ex) { feedback.setText(ex.getMessage()); } });
        HBox row = new HBox(8, who, role, approve, reject, feedback); row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(8, 0, 8, 0)); return row;
    }

    private HBox activeUserRow(ManagedUser managed, User admin) {
        Label who = new Label(managed.username() + " • " + managed.role()); who.setMinWidth(220);
        ComboBox<String> role = new ComboBox<>(); role.getItems().addAll("VIEWER", "INVESTIGATOR", "ADMIN"); role.setValue(managed.role());
        Button saveRole = new Button("Update role");
        Button revoke = new Button("Revoke access"); Label feedback = new Label();
        boolean selfAccount = managed.id() == admin.id(); saveRole.setDisable(selfAccount);
        saveRole.setOnAction(event -> {
            try { users.changeRole(managed.id(), role.getValue(), admin.id()); showAccountManagement(admin); }
            catch (RuntimeException ex) { feedback.setText(ex.getMessage()); }
        });
        boolean self = managed.id() == admin.id();
        revoke.setDisable(self);
        if (self) revoke.setTooltip(new Tooltip("You cannot revoke your own active administrator account."));
        revoke.setOnAction(event -> {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                    "Revoke access for " + managed.username() + "? They will no longer be able to sign in.",
                    ButtonType.CANCEL, ButtonType.OK);
            confirm.setTitle("Confirm access revocation"); confirm.setHeaderText("Revoke user access");
            confirm.showAndWait().ifPresent(choice -> {
                if (choice == ButtonType.OK) {
                    try { users.revokeAccess(managed.id(), admin.id()); showAccountManagement(admin); }
                    catch (RuntimeException ex) { feedback.setText(ex.getMessage()); }
                }
            });
        });
        HBox row = new HBox(10, who, role, saveRole, revoke, feedback); row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(6, 0, 6, 0)); return row;
    }

    private VBox header(Label... labels) {
        VBox b = new VBox(8); b.getChildren().addAll(labels); b.setPadding(new Insets(26, 30, 25, 30));
        b.setStyle("-fx-background-color:#111d2e;"); return b;
    }
    private VBox field(String name, Control control) {
        Label label = new Label(name); label.setStyle("-fx-text-fill:#526176;-fx-font-size:10px;-fx-font-weight:bold;");
        control.setStyle("-fx-font-size:13px;"); return new VBox(6, label, control);
    }
    private Button primary(String text) {
        Button b = new Button(text); b.setDefaultButton(true); b.setMaxWidth(Double.MAX_VALUE);
        b.setStyle("-fx-background-color:#087f70;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:11 16;");
        return b;
    }
    private Label hint(String text) {
        Label l = new Label(text); l.setWrapText(true); l.setStyle("-fx-text-fill:#64748b;-fx-font-size:12px;"); return l;
    }
    private void error(Label l, String text) {
        l.setText(text == null ? "Operation failed." : text); l.setStyle("-fx-text-fill:#b42318;-fx-font-size:12px;");
    }
    private void info(Label l, String text) {
        l.setText(text); l.setStyle("-fx-text-fill:#a15c00;-fx-font-size:12px;");
    }
    private void card(VBox v) {
        v.setPadding(new Insets(28)); v.setMaxWidth(600); v.setStyle("-fx-background-color:white;-fx-background-radius:12;");
    }
    private void root(VBox header, VBox content, double width, double height) {
        BorderPane root = new BorderPane(); root.setTop(header);
        StackPane center = new StackPane(content); center.setPadding(new Insets(24)); center.setStyle("-fx-background-color:#edf2f7;");
        root.setCenter(center);
        Label footer = new Label("Academic prototype • Java 23 + JavaFX + SQLite");
        footer.setStyle("-fx-text-fill:#9aa8ba;-fx-font-size:11px;");
        HBox foot = new HBox(footer); foot.setPadding(new Insets(16, 30, 16, 30)); foot.setStyle("-fx-background-color:#edf2f7;");
        root.setBottom(foot); stage.setTitle("Digital Evidence Integrity System");
        stage.setMinWidth(720); stage.setMinHeight(540); stage.setScene(new Scene(root, width, height)); stage.show();
    }
    public static void main(String[] args) { launch(args); }
}

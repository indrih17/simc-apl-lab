package lab.simc;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate.Result;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import java.util.Collections;
import java.util.WeakHashMap;
import java.util.Map;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiFile;
import com.intellij.util.ProcessingContext;

public final class SimcCompletion extends CompletionContributor implements DumbAware {
    private static final Map<Document,Snapshot> CACHE=Collections.synchronizedMap(new WeakHashMap<>());

    private static void collect(AplWords words, Document document) {
        long stamp = document.getModificationStamp();
        Snapshot snapshot = CACHE.get(document);
        if (snapshot == null || snapshot.stamp() != stamp) {
            AplWords local = new AplWords();
            String text = document.getText();
            local.add(text, true);
            String profile = EngineWords.profile(text);
            if (profile != null) {
                String[] parts = profile.split(":");
                local.profile(parts[0], parts[1]);
            }

            CACHE.put(document, snapshot = new Snapshot(stamp, local));
        }

        words.merge(snapshot.words());
    }

    static String before(Editor editor, int offset) {
        Document document = editor.getDocument();
        return document.getCharsSequence().subSequence(document.getLineStartOffset(document.getLineNumber(offset)), offset).toString();
    }

    public SimcCompletion() {
        this.extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<CompletionParameters>() {
            protected void addCompletions(CompletionParameters parameters, ProcessingContext context, CompletionResultSet result) {
                Editor editor = parameters.getEditor();
                String line = SimcCompletion.before(editor, parameters.getOffset());
                Project project = parameters.getOriginalFile().getProject();
                if (!line.contains("#")) {
                    AplWords words = new AplWords();
                    Document document = editor.getDocument();
                    SimcCompletion.collect(words, document);
                    String base = project.getBasePath();
                    VirtualFile suite = base == null ? null : LocalFileSystem.getInstance().findFileByPath(base + "/Suite");
                    if (suite != null) {
                        for(VirtualFile file : suite.getChildren()) {
                            if (!file.isDirectory() && "simc".equalsIgnoreCase(file.getExtension()) && file.getLength() <= 1048576L) {
                                Document other = FileDocumentManager.getInstance().getDocument(file);
                                if (other != null && other != document) {
                                    SimcCompletion.collect(words, other);
                                }
                            }
                        }
                    }

                    VirtualFile characters = suite == null ? null : suite.findChild("characters");
                    if (characters != null) {
                        for(VirtualFile file : characters.getChildren()) {
                            if (!file.isDirectory() && "simc".equalsIgnoreCase(file.getExtension()) && file.getLength() <= 524288L) {
                                Document other = FileDocumentManager.getInstance().getDocument(file);
                                if (other != null && other != document) {
                                    SimcCompletion.collect(words, other);
                                }
                            }
                        }
                    }

                    EngineWords.include(project, words);
                    AplWords.Options options = words.suggest(line);
                    if (options != null) {
                        CompletionResultSet matches = result.withPrefixMatcher(options.prefix());

                        for(String value : options.values()) {
                            LookupElementBuilder element = LookupElementBuilder.create(value);
                            String hint = words.hint(line, value);
                            if (!hint.isBlank()) {
                                element = element.withTailText("   " + hint, true);
                            }

                            if (value.endsWith(".") || value.endsWith("=") || value.endsWith("/")) {
                                element = element.withInsertHandler((insertion, item) -> AutoPopupController.getInstance(project).scheduleAutoPopup(insertion.getEditor()));
                            }

                            matches.addElement(element);
                        }

                        result.stopHere();
                    }
                }
            }
        });
    }

    private static record Snapshot(long stamp, AplWords words) {
    }

    public static final class Popup extends TypedHandlerDelegate {
        public TypedHandlerDelegate.Result checkAutoPopup(char typed, Project project, Editor editor, PsiFile file) {
            if (file.getLanguage() == Simc.LANG && "./=,&|!".indexOf(typed) >= 0 && !SimcCompletion.before(editor, editor.getCaretModel().getOffset()).contains("#")) {
                AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
                return Result.STOP;
            } else {
                return Result.CONTINUE;
            }
        }
    }
}

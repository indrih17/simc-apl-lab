package lab.simc;

import com.intellij.codeInsight.highlighting.*;
import com.intellij.extapi.psi.*;
import com.intellij.lang.*;
import com.intellij.lang.folding.*;
import com.intellij.lexer.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.colors.*;
import com.intellij.openapi.fileTypes.*;
import com.intellij.openapi.options.colors.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.*;
import com.intellij.psi.tree.*;
import com.intellij.util.Consumer;
import javax.swing.Icon;
import java.util.*;
import java.util.regex.*;

public final class Simc {
    static final Language LANG=new Language("SimulationCraft") {};
    public static final class Type extends LanguageFileType {
        public static final Type INSTANCE=new Type();
        private Type(){super(LANG);}
        public String getName(){return "SimulationCraft";}
        public String getDescription(){return "SimulationCraft profile and APL";}
        public String getDefaultExtension(){return "simc";}
        public Icon getIcon(){return com.intellij.icons.AllIcons.FileTypes.Config;}
    }
    enum Kind {
        KEY("Action parameter or equipment slot", 0x656A71, 0x7CC8F0),
        CONDITION("Condition keyword", 0x365C7B, 0x7CC8F0),
        LIST("Action list", 0x484E55, 0xFFBB33),
        SPELL("Action", 0x80561E, 0x00D9F7),
        DOMAIN("Expression prefix", 0x60656C, 0xE0E0E0),
        NAME("Identifier", 0x30353B, 0xE0E0E0),
        FIELD("Property", 0x51575D, 0xE0E0E0),
        VALUE("Expression value", 0x30353B, 0xE0E0E0),
        NUMBER("Number", 0x30353B, 0xF8C555),
        CLASS("Player class", 0x005D90, 0x00D9F7),
        OPTION_KEY("Profile or item option", 0x704398, 0xC4A0FF),
        MACRO("Macro", 0x993561, 0xF58CBA),
        QUOTED("Quoted string", 0x167045, 0x00FF88),
        STRING("Profile value", 0x30353B, 0xE0E0E0),
        LOGIC("Logical operator", 0x414951, 0xFF6070),
        OP("Operator", 0x666B70, 0xFF6070),
        COMMENT("Comment", 0x707579, 0x7A8A80),
        HEAD("Action header", 0x80561E, 0xFFBB33),
        DELIM("Separator", 0x666B70, 0xA0A0A0),
        LP("Parentheses", 0x80561E, 0xFFD700),
        RP,
        LP2("Nested parentheses", 0x84318B, 0xDA70D6),
        RP2,
        LP3("Third-level parentheses", 0x005D90, 0x00D9F7),
        RP3,
        LP4("Fourth-level parentheses", 0x357000, 0x7FFF00),
        RP4,
        LP5("Fifth-level parentheses", 0xA44600, 0xFF8C42),
        RP5,
        LP6("Sixth-level parentheses", 0xA22065, 0xFF69B4),
        RP6,
        LB,
        RB,
        LC,
        RC,
        SEP("Expression punctuation", 0x30353B, 0xE0E0E0);

        final IElementType token=new IElementType("SIMC_"+name(),LANG);
        final String label;
        final TextAttributesKey[] keys;
        Kind(){label=null;keys=TextAttributesKey.EMPTY_ARRAY;}
        Kind(String label, int light, int dark){
            this.label=label;
            int style = switch (name()) {
                case "COMMENT" -> java.awt.Font.ITALIC;
                case "SPELL", "HEAD", "LIST" -> java.awt.Font.BOLD;
                default -> java.awt.Font.PLAIN;
            };
            var attributes = new com.intellij.openapi.editor.markup.TextAttributes(
                new com.intellij.ui.JBColor(light, dark), null, null, null, style);
            keys=new TextAttributesKey[]{TextAttributesKey.createTextAttributesKey("SIMC_RAIDBOTS_"+name(), attributes)};
        }
    }

    private static final class Parens {
        static final Kind[] OPEN={Kind.LP,Kind.LP2,Kind.LP3,Kind.LP4,Kind.LP5,Kind.LP6};
        static final Kind[] CLOSE={Kind.RP,Kind.RP2,Kind.RP3,Kind.RP4,Kind.RP5,Kind.RP6};
    }

    // State describes the position before the current token, including incremental restarts.
    public static final class Scan extends LexerBase {
        private static final int START=0,HEADER=1,OPTION=2,ACTION=3,ARG=4,EXPR=5,
            GROUP=6,PATH=7,MEMBER=8,PROFILE=9,PARAM=10,LIST_CALL=11,LIST_KEY=12,LIST_VALUE=13,
            ITEM=14,ITEM_KEY=15,EVENT=16,EVENT_VALUE=17;
        private static final Set<String> CLASSES=Set.of("deathknight","demonhunter","druid","evoker",
            "hunter","mage","monk","paladin","priest","rogue","shaman","warlock","warrior");
        private static final Set<String> SLOTS=Set.of("head","neck","shoulder","shoulders","back","chest",
            "shirt","tabard","wrist","wrists","hands","waist","legs","feet","finger1","finger2",
            "trinket1","trinket2","main_hand","off_hand","ranged");
        private CharSequence text;
        private int start,end,limit,state,next,depth,initialDepth;
        private IElementType token;
        public void start(CharSequence s,int from,int to,int initial){
            text=s;end=from;limit=to;next=initial&31;depth=initial>>>5;advance();
        }
        public int getState(){return state|(initialDepth<<5);}
        public IElementType getTokenType(){return token;}
        public int getTokenStart(){return start;}
        public int getTokenEnd(){return end;}
        public CharSequence getBufferSequence(){return text;}
        public int getBufferEnd(){return limit;}
        private char at(int i){return i<limit?text.charAt(i):0;}
        private boolean word(char c){return c=='_'||Character.isLetterOrDigit(c);}
        private void emit(Kind k,int after){token=k.token;next=after;}
        public void advance(){
            start=end;state=next;initialDepth=depth;
            if(start>=limit){token=null;return;}
            char c=at(end++);
            if(Character.isWhitespace(c)){
                do {
                    if(c=='\n'||c=='\r'){next=START;depth=0;}
                    c=at(end);
                    if(!Character.isWhitespace(c))break;
                    end++;
                }while(true);
                token=TokenType.WHITE_SPACE;return;
            }
            if(c=='$'&&at(end)=='('){
                int p=end+1;
                while(word(at(p)))p++;
                if(p>end+1&&at(p)==')'){
                    end=p+1;
                    emit(Kind.MACRO,state==START?OPTION:state);return;
                }
            }
            if(c=='#'){
                while(end<limit&&at(end)!='\n'&&at(end)!='\r')end++;
                emit(Kind.COMMENT,START);return;
            }
            if(c=='"'||c=='\''){
                while(end<limit&&at(end)!='\r'&&at(end)!='\n'){
                    char ch=at(end++);
                    if(ch==c)break;
                    if(ch=='\\'&&end<limit&&at(end)!='\r'&&at(end)!='\n')end++;
                }
                emit(Kind.QUOTED,state);return;
            }
            if(word(c)){
                while(word(at(end)))end++;
                String w=text.subSequence(start,end).toString();
                if(state==START){
                    if(w.equals("actions"))emit(Kind.HEAD,HEADER);
                    else if(w.equals("raid_events"))emit(Kind.OPTION_KEY,EVENT);
                    else if(CLASSES.contains(w))emit(Kind.CLASS,OPTION);
                    else if(SLOTS.contains(w))emit(Kind.KEY,ITEM);
                    else if(w.equals("profileset")&&at(end)=='.'&&at(end+1)=='"'){
                        int p=end+2;
                        while(p<limit&&at(p)!='"'&&at(p)!='\n'&&at(p)!='\r')p++;
                        if(at(p)=='"'){end=p+1;if(at(end)=='+')end++;emit(Kind.KEY,OPTION);}
                        else emit(Kind.OPTION_KEY,OPTION);
                    }else emit(Kind.OPTION_KEY,OPTION);
                    return;
                }
                if(state==HEADER||state==LIST_VALUE){emit(state==HEADER?Kind.LIST:Kind.NAME,state==HEADER?HEADER:ARG);return;}
                if(state==ACTION){
                    emit(Kind.SPELL,w.equals("call_action_list")||w.equals("run_action_list")?LIST_CALL:ARG);return;
                }
                if(state==PARAM||state==LIST_KEY){
                    emit(w.equals("if")||w.equals("target_if")?Kind.CONDITION:Kind.KEY,state==LIST_KEY&&w.equals("name")?LIST_VALUE:ARG);return;
                }
                if(state==OPTION||state==ITEM_KEY){emit(Kind.OPTION_KEY,state);return;}
                if(Character.isDigit(c)&&w.chars().allMatch(Character::isDigit)){
                    if(at(end)=='.'&&Character.isDigit(at(end+1))){
                        end++;while(Character.isDigit(at(end)))end++;
                    }
                    emit(Kind.NUMBER,isValue()?state:EXPR);return;
                }
                if(isValue()){emit(Kind.STRING,state);return;}
                if(state==MEMBER){
                    emit(at(end)=='.'||endOfPathIsName(start)?Kind.NAME:Kind.FIELD,PATH);return;
                }
                emit(at(end)=='.'?Kind.DOMAIN:Kind.VALUE,at(end)=='.'?GROUP:EXPR);return;
            }
            switch(c){
                case ',' -> emit(Kind.DELIM,switch(state){
                    case LIST_CALL -> LIST_KEY;
                    case ITEM -> ITEM_KEY;
                    case PROFILE,EVENT_VALUE -> state;
                    default -> PARAM;
                });
                case ':' -> emit(Kind.DELIM,state);
                case '.' -> emit(state==HEADER?Kind.HEAD:Kind.SEP,state==HEADER||state==OPTION?state:MEMBER);
                case '=' -> emit(state==EVENT_VALUE?Kind.STRING:Kind.OP,switch(state){
                    case HEADER -> ACTION;
                    case OPTION -> PROFILE;
                    case ITEM,ITEM_KEY -> ITEM;
                    case EVENT,EVENT_VALUE -> EVENT_VALUE;
                    case LIST_VALUE -> LIST_VALUE;
                    default -> EXPR;
                });
                case '+' -> emit(state==HEADER?Kind.HEAD:state==EVENT||state==OPTION?Kind.OPTION_KEY:Kind.OP,
                    state==HEADER||state==OPTION||state==EVENT||isValue()?state:EXPR);
                case '/' -> emit(Kind.DELIM,state==ACTION||isValue()?state:EXPR);
                case '!', '&','|','^' -> {if(c=='!'&&at(end)=='=')end++;emit(Kind.LOGIC,EXPR);}
                case '<','>' -> {if(at(end)=='=')end++;emit(Kind.OP,EXPR);}
                case '(' -> emit(Parens.OPEN[depth++%Parens.OPEN.length],EXPR);
                case ')' -> {depth=Math.max(0,depth-1);emit(Parens.CLOSE[depth%Parens.CLOSE.length],EXPR);}
                case '[' -> emit(Kind.LB,EXPR);
                case ']' -> emit(Kind.RB,EXPR);
                case '{' -> emit(Kind.LC,EXPR);
                case '}' -> emit(Kind.RC,EXPR);
                default -> emit(Kind.OP,isValue()?state:EXPR);
            }
        }
        private boolean isValue(){return state==PROFILE||state==ITEM||state==EVENT_VALUE;}
        private boolean endOfPathIsName(int i){
            if(i<2)return false;
            int p=i-2;while(p>=0&&word(text.charAt(p)))p--;
            return switch(text.subSequence(p+1,i-1).toString()){
                case "variable","equipped","action","prev","active_dot","spell_targets","fight_style" -> true;
                default -> false;
            };
        }
    }
    public static final class Paint extends SyntaxHighlighterBase {
        public Lexer getHighlightingLexer(){return new Scan();}
        public TextAttributesKey[] getTokenHighlights(IElementType t){
            for(int i=0;i<Parens.CLOSE.length;i++)if(t==Parens.CLOSE[i].token)return Parens.OPEN[i].keys;
            if(t==Kind.LB.token||t==Kind.RB.token||t==Kind.LC.token||t==Kind.RC.token)return Kind.SEP.keys;
            for(Kind k:KINDS)if(t==k.token)return k.keys;
            return TextAttributesKey.EMPTY_ARRAY;
        }
        private static final Kind[] KINDS=Kind.values();
    }
    public static final class Factory extends SyntaxHighlighterFactory {
        public SyntaxHighlighter getSyntaxHighlighter(Project p,VirtualFile f){return new Paint();}
    }
    public static final class Colors implements ColorSettingsPage {
        public String getDisplayName(){return "SimulationCraft";}
        public Icon getIcon(){return Type.INSTANCE.getIcon();}
        public SyntaxHighlighter getHighlighter(){return new Paint();}
        public AttributesDescriptor[] getAttributeDescriptors(){
            return Arrays.stream(Kind.values()).filter(k->k.label!=null)
                .map(k->new AttributesDescriptor(k.label,k.keys[0])).toArray(AttributesDescriptor[]::new);
        }
        public ColorDescriptor[] getColorDescriptors(){return ColorDescriptor.EMPTY_ARRAY;}
        public Map<String,TextAttributesKey> getAdditionalHighlightingTagToDescriptorMap(){return null;}
        public String getDemoText(){return """
            # Guardian rotation
            druid="Example"
            spec=guardian
            actions=call_action_list,name=bear
            actions.bear=auto_attack
            actions.bear+=/ironfur,if=rage>=40&!buff.ironfur.up
            actions.bear+=/thrash,if=talent.lunar_calling.enabled|active_enemies>1
            raid_events+=/adds,count=3,first=12.5,duration=15
            """;}
    }
    public static final class Definition implements ParserDefinition {
        private static final IFileElementType ROOT=new IFileElementType(LANG);
        public Lexer createLexer(Project p){return new Scan();}
        public PsiParser createParser(Project p){return (root,b)->{
            var marker=b.mark();
            while(!b.eof())b.advanceLexer();
            marker.done(root);
            return b.getTreeBuilt();
        };}
        public IFileElementType getFileNodeType(){return ROOT;}
        public TokenSet getCommentTokens(){return TokenSet.create(Kind.COMMENT.token);}
        public TokenSet getStringLiteralElements(){return TokenSet.create(Kind.STRING.token,Kind.QUOTED.token);}
        public PsiElement createElement(ASTNode n){return new com.intellij.extapi.psi.ASTWrapperPsiElement(n);}
        public PsiFile createFile(FileViewProvider provider){
            return new PsiFileBase(provider,LANG){
                public FileType getFileType(){return Type.INSTANCE;}
                public String toString(){return "SimulationCraft file";}
            };
        }
    }
    public static final class Comments implements Commenter {
        public String getLineCommentPrefix(){return "#";}
        public String getBlockCommentPrefix(){return null;}
        public String getBlockCommentSuffix(){return null;}
        public String getCommentedBlockCommentPrefix(){return null;}
        public String getCommentedBlockCommentSuffix(){return null;}
    }
    public static final class Pairs implements PairedBraceMatcher {
        public BracePair[] getPairs(){
            var pairs=new BracePair[Parens.OPEN.length+2];
            for(int i=0;i<Parens.OPEN.length;i++)pairs[i]=new BracePair(Parens.OPEN[i].token,Parens.CLOSE[i].token,false);
            pairs[Parens.OPEN.length]=new BracePair(Kind.LB.token,Kind.RB.token,false);
            pairs[Parens.OPEN.length+1]=new BracePair(Kind.LC.token,Kind.RC.token,false);
            return pairs;
        }
        public boolean isPairedBracesAllowedBeforeType(IElementType l,IElementType r){return true;}
        public int getCodeConstructStart(PsiFile f,int start){return start;}
    }
    public static final class Folds extends FoldingBuilderEx implements DumbAware {
        private static final Pattern HEAD=Pattern.compile("[ \\t]*(actions(?:\\.[\\w]+)?)[ \\t]*\\+?=");
        public FoldingDescriptor[] buildFoldRegions(PsiElement root,Document doc,boolean quick){
            List<FoldingDescriptor> result=new ArrayList<>();
            Matcher m=HEAD.matcher(doc.getImmutableCharSequence());
            String group=null;
            int first=0,last=0;
            for(int i=0;i<=doc.getLineCount();i++){
                boolean found=i<doc.getLineCount()&&m.region(doc.getLineStartOffset(i),doc.getLineEndOffset(i)).lookingAt();
                String key=found?m.group(1):null;
                if(group!=null&&!group.equals(key)){
                    if(last>first)result.add(new FoldingDescriptor(root.getNode(),
                        new TextRange(doc.getLineStartOffset(first),doc.getLineEndOffset(last)),null,
                        group+"  :  ("+(last-first+1)+")"));
                    group=null;
                }
                if(found){
                    if(group==null){first=i;group=key;}
                    last=i;
                }
            }
            return result.toArray(FoldingDescriptor[]::new);
        }
        public String getPlaceholderText(ASTNode n){return ":";}
        public boolean isCollapsedByDefault(ASTNode n){return false;}
    }
    public static final class Occurrences implements HighlightUsagesHandlerFactory,DumbAware {
        private static boolean eligible(PsiElement e){
            if(e==null||e.getNode()==null)return false;
            var t=e.getNode().getElementType();
            return t==Kind.SPELL.token||t==Kind.LIST.token||t==Kind.NAME.token||t==Kind.VALUE.token;
        }
        public HighlightUsagesHandlerBase<PsiElement> createHighlightUsagesHandler(Editor editor,PsiFile file){
            if(file.getLanguage()!=LANG)return null;
            int pos=editor.getCaretModel().getOffset();
            PsiElement at=file.findElementAt(pos);
            PsiElement target=eligible(at)?at:pos>0?file.findElementAt(pos-1):null;
            if(!eligible(target))return null;
            return new HighlightUsagesHandlerBase<PsiElement>(editor,file){
                public List<PsiElement> getTargets(){return List.of(target);}
                protected void selectTargets(List<? extends PsiElement> all,Consumer<? super List<? extends PsiElement>> c){c.consume(all);}
                public void computeUsages(List<? extends PsiElement> targets){
                    String word=target.getText();
                    for(PsiElement e=file.getFirstChild();e!=null;e=e.getNextSibling()){
                        if(eligible(e)&&e.textMatches(word))myReadUsages.add(e.getTextRange());
                    }
                }
            };
        }
    }
}

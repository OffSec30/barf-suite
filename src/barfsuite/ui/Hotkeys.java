package barfsuite.ui;

import barfsuite.core.Settings;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * The suite's hotkeys: the actions that can have one, the keys they are bound
 * to under Settings &gt; User interface &gt; Hotkeys, and the dispatcher that
 * carries a pressed hotkey out.
 *
 * An action is carried out by name. The dispatcher looks for a menu item of
 * that name in the context menu of whatever has the focus, then in the
 * window's menu bar, so an action works wherever its menu item is on offer and
 * a new menu item needs no wiring here. Text editing and tab switching, which
 * have no menu item, are handled directly.
 */
public final class Hotkeys {
    private Hotkeys() {}

    /** @param icon the name of the mark shown beside the action on the settings page, or empty */
    public record Action(String name, String category, String def, String icon) {
        /** The action's name in the user's language; the English name stays the stored key and the menu text. */
        public String nameL() { return Lang.t(name, namePt(name)); }
        /** The category in the user's language. */
        public String categoryL() { return Lang.t(category, categoryPt(category)); }
    }

    /** The Portuguese for an action's name; the English name remains the settings key and the text the dispatcher looks for. */
    private static String namePt(String n) {
        return switch (n) {
            case "Send to Repeater" -> "Enviar para o Repeater";
            case "Send to Intruder" -> "Enviar para o Intruder";
            case "Send to Comparer" -> "Enviar para o Comparador";
            case "Send request to Comparer" -> "Enviar requisição para o Comparador";
            case "Send response to Comparer" -> "Enviar resposta para o Comparador";
            case "Send to Decoder" -> "Enviar para o Decodificador";
            case "Send to Organizer" -> "Enviar para o Organizador";
            case "Send to Sequencer" -> "Enviar para o Sequencer";
            case "Add to scope" -> "Adicionar ao escopo";
            case "Remove from scope" -> "Remover do escopo";
            case "Copy URL" -> "Copiar URL";
            case "Copy as curl command (bash)" -> "Copiar como comando curl (bash)";
            case "Copy links in response" -> "Copiar links da resposta";
            case "Create collection" -> "Criar coleção";
            case "Rename collection" -> "Renomear coleção";
            case "Delete collection" -> "Excluir coleção";
            case "Delete item(s)" -> "Excluir item(ns)";
            case "Save message to file" -> "Salvar mensagem em arquivo";
            case "Save Repeater tab history" -> "Salvar histórico da aba do Repeater";
            case "Add to site map" -> "Adicionar ao mapa do site";
            case "Open response in browser" -> "Abrir resposta no navegador";
            case "Open request in browser (original session)" -> "Abrir requisição no navegador (sessão original)";
            case "Open request in browser (current session)" -> "Abrir requisição no navegador (sessão atual)";
            case "Add notes" -> "Adicionar notas";
            case "Add highlight" -> "Adicionar destaque";
            case "Active scan selected message" -> "Scan ativo da mensagem selecionada";
            case "Add payload position" -> "Adicionar posição de payload";
            case "Add to existing issue" -> "Adicionar ao issue existente";
            case "Analyze target" -> "Analisar alvo";
            case "Audit again" -> "Auditar novamente";
            case "Backspace word" -> "Apagar palavra anterior";
            case "Base64 URL-decode" -> "Decodificar Base64 URL";
            case "Base64 URL-encode" -> "Codificar Base64 URL";
            case "Base64-decode" -> "Decodificar Base64";
            case "Base64-encode" -> "Codificar Base64";
            case "Cancel" -> "Cancelar";
            case "Certain" -> "Certo";
            case "Change method" -> "Alterar método";
            case "Change request method" -> "Alterar método da requisição";
            case "Clear highlight" -> "Limpar destaque";
            case "Clear history" -> "Limpar histórico";
            case "Clear interaction history" -> "Limpar histórico de interações";
            case "Clear log" -> "Limpar log";
            case "Clear payload positions" -> "Limpar posições de payload";
            case "Close all tabs" -> "Fechar todas as abas";
            case "Close all tabs in group" -> "Fechar todas as abas do grupo";
            case "Close other tabs" -> "Fechar outras abas";
            case "Close other tabs in group" -> "Fechar outras abas do grupo";
            case "Close tab" -> "Fechar aba";
            case "Close tabs to the left" -> "Fechar abas à esquerda";
            case "Close tabs to the right" -> "Fechar abas à direita";
            case "Collapse branch" -> "Recolher ramificação";
            case "Compare site maps" -> "Comparar mapas do site";
            case "Copy" -> "Copiar";
            case "Copy collection link" -> "Copiar link da coleção";
            case "Copy name" -> "Copiar nome";
            case "Copy prettified" -> "Copiar formatado";
            case "Copy to new collection" -> "Copiar para nova coleção";
            case "Cut" -> "Recortar";
            case "Define extract grep from response" -> "Definir grep de extração a partir da resposta";
            case "Delete" -> "Excluir";
            case "Delete custom scan checks" -> "Excluir verificações de scan personalizadas";
            case "Delete issues" -> "Excluir issues";
            case "Delete line" -> "Excluir linha";
            case "Delete selected interactions" -> "Excluir interações selecionadas";
            case "Delete word" -> "Apagar palavra seguinte";
            case "Detach tab" -> "Destacar aba";
            case "Discover content" -> "Descobrir conteúdo";
            case "Done" -> "Concluído";
            case "Drop" -> "Descartar";
            case "Drop all intercepted messages" -> "Descartar todas as mensagens interceptadas";
            case "Drop intercepted message" -> "Descartar mensagem interceptada";
            case "Duplicate collection" -> "Duplicar coleção";
            case "Duplicate custom scan checks" -> "Duplicar verificações de scan personalizadas";
            case "Duplicate tab" -> "Duplicar aba";
            case "Edit" -> "Editar";
            case "Edit and resend" -> "Editar e reenviar";
            case "Edit custom scan check" -> "Editar verificação de scan personalizada";
            case "Edit group" -> "Editar grupo";
            case "Expand branch" -> "Expandir ramificação";
            case "Expand requested items" -> "Expandir itens requisitados";
            case "Export as EML" -> "Exportar como EML";
            case "Export CSV" -> "Exportar CSV";
            case "False positive" -> "Falso positivo";
            case "Find comments" -> "Localizar comentários";
            case "Find references" -> "Localizar referências";
            case "Find scripts" -> "Localizar scripts";
            case "Firm" -> "Firme";
            case "For this directory" -> "Para este diretório";
            case "For this file extension" -> "Para esta extensão de arquivo";
            case "Form URL-encoded" -> "Formulário URL-codificado";
            case "Forward" -> "Encaminhar";
            case "Forward all intercepted messages" -> "Encaminhar todas as mensagens interceptadas";
            case "Forward intercepted message" -> "Encaminhar mensagem interceptada";
            case "Forward intercepted request and intercept the response" -> "Encaminhar requisição interceptada e interceptar a resposta";
            case "From this host" -> "Deste host";
            case "From this IP address" -> "Deste endereço IP";
            case "Go to Sequencer" -> "Ir para o Sequencer";
            case "Generate CSRF PoC" -> "Gerar PoC de CSRF";
            case "Go back in tab history" -> "Voltar no histórico da aba";
            case "Go forward in tab history" -> "Avançar no histórico da aba";
            case "Go previous paragraph (with selection)" -> "Ir ao parágrafo anterior (com seleção)";
            case "Go to Proxy > Match and replace" -> "Ir para Proxy > Correspondência e substituição";
            case "Go to Extensions > Custom checks" -> "Ir para Extensões > Verificações personalizadas";
            case "Go to Extensions > Installed" -> "Ir para Extensões > Instaladas";
            case "Go to Intruder" -> "Ir para o Intruder";
            case "Go to item in site map" -> "Ir para o item no mapa do site";
            case "Go to Logger" -> "Ir para o Logger";
            case "Go to next paragraph" -> "Ir ao próximo parágrafo";
            case "Go to next paragraph (with text selection)" -> "Ir ao próximo parágrafo (com seleção de texto)";
            case "Go to next tab" -> "Ir para a próxima aba";
            case "Go to next word" -> "Ir à próxima palavra";
            case "Go to next word (with text selection)" -> "Ir à próxima palavra (com seleção de texto)";
            case "Go to Organizer" -> "Ir para o Organizador";
            case "Go to previous paragraph" -> "Ir ao parágrafo anterior";
            case "Go to previous tab" -> "Ir para a aba anterior";
            case "Go to previous word" -> "Ir à palavra anterior";
            case "Go to previous word (with text selection)" -> "Ir à palavra anterior (com seleção de texto)";
            case "Go to Proxy" -> "Ir para o Proxy";
            case "Go to Proxy > HTTP history" -> "Ir para Proxy > Histórico HTTP";
            case "Go to Proxy > Intercept" -> "Ir para Proxy > Interceptação";
            case "Go to Proxy > WebSockets history" -> "Ir para Proxy > Histórico de WebSockets";
            case "Go to Repeater" -> "Ir para o Repeater";
            case "Go to Repeater tab" -> "Ir para a aba do Repeater";
            case "Mark as read" -> "Marcar como lido";
            case "Medium" -> "Média";
            case "Move to new collection" -> "Mover para nova coleção";
            case "Multipart" -> "Multipart";
            case "New Collaborator tab" -> "Nova aba do Collaborator";
            case "New group" -> "Novo grupo";
            case "New HTTP tab" -> "Nova aba HTTP";
            case "New Intruder tab" -> "Nova aba do Intruder";
            case "New tab group" -> "Novo grupo de abas";
            case "New WebSocket tab" -> "Nova aba de WebSocket";
            case "Next search result in editor" -> "Próximo resultado de pesquisa no editor";
            case "Open All issues panel" -> "Abrir o painel de todos os issues";
            case "Open command palette" -> "Abrir paleta de comandos";
            case "Open Event log" -> "Abrir log de eventos";
            case "Open new scan launcher" -> "Abrir novo iniciador de scan";
            case "Open search window" -> "Abrir janela de pesquisa";
            case "Open settings window" -> "Abrir janela de configurações";
            case "Passive scan selected message" -> "Scan passivo da mensagem selecionada";
            case "Paste" -> "Colar";
            case "Previous search result in editor" -> "Resultado de pesquisa anterior no editor";
            case "Redo" -> "Refazer";
            case "Schedule task" -> "Agendar tarefa";
            case "Scrolling view" -> "Visão com rolagem";
            case "Search" -> "Pesquisar";
            case "Search in editor" -> "Pesquisar no editor";
            case "Search tab names" -> "Pesquisar nomes de abas";
            case "Select all" -> "Selecionar tudo";
            case "Select response view" -> "Selecionar visão da resposta";
            case "Send" -> "Enviar";
            case "Send Repeater request" -> "Enviar requisição do Repeater";
            case "Send to Custom scan checks editor" -> "Enviar para o editor de verificações de scan personalizadas";
            case "Set introspection query" -> "Definir consulta de introspecção";
            case "Set legacy introspection query" -> "Definir consulta de introspecção legada";
            case "Share collection" -> "Compartilhar coleção";
            case "Show details in new window" -> "Mostrar detalhes em nova janela";
            case "Show insertion points" -> "Mostrar pontos de inserção";
            case "Show new history window" -> "Mostrar nova janela de histórico";
            case "To this IP address" -> "Para este endereço IP";
            case "Toggle between last-used body encodings" -> "Alternar entre as últimas codificações de corpo usadas";
            case "Toggle confidence" -> "Alternar confiança";
            case "Toggle display non-printable characters" -> "Alternar exibição de caracteres não imprimíveis";
            case "Toggle hide uninteresting headers" -> "Alternar ocultação de headers irrelevantes";
            case "Toggle interception on/off" -> "Alternar interceptação ligada/desligada";
            case "Toggle line wrapping" -> "Alternar quebra de linha";
            case "Toggle live URL-encoding" -> "Alternar codificação de URL ao vivo";
            case "Toggle prettify" -> "Alternar formatação";
            case "Toggle severity" -> "Alternar severidade";
            case "Toggle side panel" -> "Alternar painel lateral";
            case "Toggle tab view" -> "Alternar visão da aba";
            case "Toggle task execution" -> "Alternar execução de tarefas";
            case "Undo" -> "Desfazer";
            case "Ungroup tabs" -> "Desagrupar abas";
            case "URL-decode" -> "Decodificar URL";
            case "URL-encode all characters" -> "Codificar todos os caracteres na URL";
            case "URL-encode all characters (Unicode)" -> "Codificar todos os caracteres na URL (Unicode)";
            case "URL-encode key characters" -> "Codificar caracteres-chave na URL";
            case "URL-encode key characters (Unicode)" -> "Codificar caracteres-chave na URL (Unicode)";
            case "Verified" -> "Verificado";
            case "With this content type" -> "Com este tipo de conteúdo";
            case "With this response code" -> "Com este código de resposta";
            case "Wrapped view" -> "Visão com quebra de linha";
            default -> n;
        };
    }

    /** The Portuguese for an action's category. */
    private static String categoryPt(String c) {
        return switch (c) {
            case "Send" -> "Enviar";
            case "Scope" -> "Escopo";
            case "Export" -> "Exportar";
            case "Organizer" -> "Organizador";
            case "Edit" -> "Editar";
            case "Annotate" -> "Anotar";
            case "Scan" -> "Scanear";
            case "Payload positions" -> "Posições de payload";
            case "Record an issue" -> "Registrar um issue";
            case "Engagement tools" -> "Ferramentas de engajamento";
            case "Audit" -> "Audit";
            case "Audit queue management" -> "Gerenciamento da fila de audit";
            case "Issue rating" -> "Classificação do issue";
            case "Collaborator" -> "Collaborator";
            case "History" -> "Histórico";
            case "Close" -> "Fechar";
            case "Group management" -> "Gerenciamento de grupos";
            case "Group" -> "Grupo";
            case "Tab" -> "Aba";
            case "Branch" -> "Ramificação";
            case "Site map" -> "Mapa do site";
            case "Manage collection" -> "Gerenciar coleção";
            case "Collections" -> "Coleções";
            case "Custom action" -> "Ação personalizada";
            case "Delete custom action" -> "Excluir ação personalizada";
            case "Custom scan checks" -> "Verificações de scan personalizadas";
            case "Issue" -> "Issue";
            case "Tab management" -> "Gerenciamento de abas";
            case "Intercept" -> "Interceptação";
            case "WebSocket" -> "WebSocket";
            case "API definitions" -> "Definições de API";
            case "Audit queue" -> "Fila de audit";
            case "Window" -> "Janela";
            case "Don't intercept requests" -> "Não interceptar requisições";
            case "Don't intercept responses" -> "Não interceptar respostas";
            case "Switch tab" -> "Trocar de aba";
            case "Go to source" -> "Ir para a origem";
            case "Table navigation" -> "Navegação da tabela";
            case "Create" -> "Criar";
            case "Move to group" -> "Mover para grupo";
            case "Add tab to group" -> "Adicionar aba ao grupo";
            case "Open" -> "Abrir";
            case "Repeater" -> "Repeater";
            case "Attack results" -> "Resultados do ataque";
            default -> c;
        };
    }

    /**
     * A component that offers a context menu puts a {@code Supplier<JPopupMenu>}
     * under this client property, so a hotkey can reach the menu's items.
     */
    public static final String MENU = "barfsuite.hotkeys.menu";

    /**
     * A menu item whose wording follows the interface's language puts the
     * canonical English action name its hotkey is stored under under this
     * client property, so the dispatcher can find it in either language.
     */
    public static final String ACTION_NAME = "barfsuite.hotkeys.actionName";

    public static final List<Action> ACTIONS = List.of(
            new Action("Send to Repeater", "Send", "Ctrl+R", "send"),
            new Action("Send to Intruder", "Send", "Ctrl+I", "send"),
            new Action("Send to Comparer", "Send", "", "send"),
            new Action("Send request to Comparer", "Send", "", "send"),
            new Action("Send response to Comparer", "Send", "", "send"),
            new Action("Send to Decoder", "Send", "", "send"),
            new Action("Send to Organizer", "Send", "Ctrl+O", "send"),
            new Action("Send to Sequencer", "Send", "", "send"),
            new Action("Add to scope", "Scope", "", "plus"),
            new Action("Remove from scope", "Scope", "", "minus"),
            new Action("Copy URL", "Export", "", "copy"),
            new Action("Copy as curl command (bash)", "Export", "", "copy"),
            new Action("Copy links in response", "Export", "", "copy"),
            new Action("Create collection", "Organizer", "", "layers"),
            new Action("Rename collection", "Organizer", "", "pencil"),
            new Action("Delete collection", "Organizer", "", "trash"),
            new Action("Delete item(s)", "Edit", "", "trash"),
            new Action("Save message to file", "Export", "", "save"),
            new Action("Save Repeater tab history", "Export", "", "save"),
            new Action("Add to site map", "Send", "", "sitemap"),
            new Action("Open response in browser", "Open in browser", "", "globe"),
            new Action("Open request in browser (original session)", "Open in browser", "", "globe"),
            new Action("Open request in browser (current session)", "Open in browser", "", "globe"),
            new Action("Add notes", "Annotate", "", "note"),
            new Action("Add highlight", "Annotate", "", "plus"),
            new Action("Active scan selected message", "Scan", "", ""),
            new Action("Add payload position", "Payload positions", "", ""),
            new Action("Add to existing issue", "Record an issue", "", ""),
            new Action("Analyze target", "Engagement tools", "", ""),
            new Action("Audit again", "Audit", "", ""),
            new Action("Backspace word", "Edit", "Ctrl+Backspace", ""),
            new Action("Base64 URL-decode", "Edit", "", ""),
            new Action("Base64 URL-encode", "Edit", "", ""),
            new Action("Base64-decode", "Edit", "Ctrl+Shift+B", ""),
            new Action("Base64-encode", "Edit", "Ctrl+B", ""),
            new Action("Cancel", "Audit queue management", "", ""),
            new Action("Certain", "Issue rating", "", ""),
            new Action("Change method", "Edit", "", ""),
            new Action("Change request method", "Edit", "", ""),
            new Action("Clear highlight", "Annotate", "", ""),
            new Action("Clear history", "History", "", ""),
            new Action("Clear interaction history", "Collaborator", "", ""),
            new Action("Clear log", "History", "", ""),
            new Action("Clear payload positions", "Payload positions", "", ""),
            new Action("Close all tabs", "Close", "", ""),
            new Action("Close all tabs in group", "Group management", "", ""),
            new Action("Close other tabs", "Close", "", ""),
            new Action("Close other tabs in group", "Group", "", ""),
            new Action("Close tab", "Tab", "", ""),
            new Action("Close tabs to the left", "Close", "", ""),
            new Action("Close tabs to the right", "Close", "", ""),
            new Action("Collapse branch", "Branch", "", ""),
            new Action("Compare site maps", "Site map", "", ""),
            new Action("Copy", "Edit", "Ctrl+C", ""),
            new Action("Copy collection link", "Manage collection", "", ""),
            new Action("Copy name", "Edit", "", ""),
            new Action("Copy prettified", "Edit", "Ctrl+Alt+C", ""),
            new Action("Copy to new collection", "Collections", "", ""),
            new Action("Cut", "Edit", "Ctrl+X", ""),
            new Action("Define extract grep from response", "Attack results", "", ""),
            new Action("Delete", "Delete custom action", "", ""),
            new Action("Delete custom scan checks", "Custom scan checks", "", ""),
            new Action("Delete issues", "Issue", "", ""),
            new Action("Delete line", "Edit", "Ctrl+D", ""),
            new Action("Delete selected interactions", "Collaborator", "", ""),
            new Action("Delete word", "Edit", "Ctrl+Delete", ""),
            new Action("Detach tab", "Tab management", "", ""),
            new Action("Discover content", "Engagement tools", "", ""),
            new Action("Done", "Annotate", "", ""),
            new Action("Drop", "Intercept", "", ""),
            new Action("Drop all intercepted messages", "Intercept", "", ""),
            new Action("Drop intercepted message", "Intercept", "", ""),
            new Action("Duplicate collection", "Manage collection", "", ""),
            new Action("Duplicate custom scan checks", "Custom scan checks", "", ""),
            new Action("Duplicate tab", "Tab", "", ""),
            new Action("Edit", "Custom action", "", ""),
            new Action("Edit and resend", "WebSocket", "", ""),
            new Action("Edit custom scan check", "Custom scan checks", "", ""),
            new Action("Edit group", "Group", "", ""),
            new Action("Expand branch", "Branch", "", ""),
            new Action("Expand requested items", "Branch", "", ""),
            new Action("Export as EML", "Export", "", ""),
            new Action("Export CSV", "Export", "", ""),
            new Action("False positive", "Issue rating", "", ""),
            new Action("Find comments", "Engagement tools", "", ""),
            new Action("Find references", "Engagement tools", "", ""),
            new Action("Find scripts", "Engagement tools", "", ""),
            new Action("Firm", "Issue rating", "", ""),
            new Action("For this directory", "Don't intercept requests", "", ""),
            new Action("For this file extension", "Don't intercept requests", "", ""),
            new Action("Form URL-encoded", "Edit", "", ""),
            new Action("Forward", "Intercept", "", ""),
            new Action("Forward all intercepted messages", "Intercept", "", ""),
            new Action("Forward intercepted message", "Intercept", "Ctrl+F", ""),
            new Action("Forward intercepted request and intercept the response", "Intercept", "", ""),
            new Action("From this host", "Don't intercept requests", "", ""),
            new Action("From this IP address", "Don't intercept responses", "", ""),
            new Action("Go to Sequencer", "Switch tab", "", ""),
            new Action("Generate CSRF PoC", "Engagement tools", "", ""),
            new Action("Go back in tab history", "Table navigation", "", ""),
            new Action("Go forward in tab history", "Table navigation", "", ""),
            new Action("Go previous paragraph (with selection)", "Edit", "Ctrl+Shift+Up", ""),
            new Action("Go to Proxy > Match and replace", "Switch tab", "", ""),
            new Action("Go to Extensions > Custom checks", "Switch tab", "", ""),
            new Action("Go to Extensions > Installed", "Switch tab", "", ""),
            new Action("Go to Intruder", "Switch tab", "Ctrl+Shift+1", ""),
            new Action("Go to item in site map", "Go to source", "", ""),
            new Action("Go to Logger", "Switch tab", "Ctrl+Shift+L", ""),
            new Action("Go to next paragraph", "Edit", "Ctrl+Down", ""),
            new Action("Go to next paragraph (with text selection)", "Edit", "Ctrl+Shift+Down", ""),
            new Action("Go to next word", "Edit", "Ctrl+Right", ""),
            new Action("Go to next word (with text selection)", "Edit", "Ctrl+Shift+Right", ""),
            new Action("Go to Organizer", "Switch tab", "Ctrl+Shift+O", ""),
            new Action("Go to previous paragraph", "Edit", "Ctrl+Up", ""),
            new Action("Go to previous word", "Edit", "Ctrl+Left", ""),
            new Action("Go to previous word (with text selection)", "Edit", "Ctrl+Shift+Left", ""),
            new Action("Go to Proxy", "Switch tab", "Ctrl+Shift+P", ""),
            new Action("Go to Proxy > HTTP history", "Switch tab", "", ""),
            new Action("Go to Proxy > Intercept", "Switch tab", "", ""),
            new Action("Go to Proxy > WebSockets history", "Switch tab", "", ""),
            new Action("Go to Repeater", "Switch tab", "Ctrl+Shift+R", ""),
            new Action("Go to Repeater tab", "Go to source", "", ""),
            new Action("Mark as read", "Collaborator", "", ""),
            new Action("Medium", "Issue rating", "", ""),
            new Action("Move to new collection", "Collections", "", ""),
            new Action("Multipart", "Edit", "", ""),
            new Action("New Collaborator tab", "Create", "", ""),
            new Action("New group", "Move to group", "", ""),
            new Action("New HTTP tab", "Create", "", ""),
            new Action("New Intruder tab", "Create", "", ""),
            new Action("New tab group", "Add tab to group", "", ""),
            new Action("New WebSocket tab", "Create", "", ""),
            new Action("Next search result in editor", "Edit", "Ctrl+Period", ""),
            new Action("Open All issues panel", "Open", "", ""),
            new Action("Open command palette", "Open", "Ctrl+K", ""),
            new Action("Open Event log", "Open", "", ""),
            new Action("Open new scan launcher", "Scan", "", ""),
            new Action("Open search window", "Open", "", ""),
            new Action("Open settings window", "Open", "", ""),
            new Action("Passive scan selected message", "Scan", "", ""),
            new Action("Paste", "Edit", "Ctrl+V", ""),
            new Action("Previous search result in editor", "Edit", "Ctrl+Comma", ""),
            new Action("Redo", "Edit", "Ctrl+Y", ""),
            new Action("Schedule task", "Engagement tools", "", ""),
            new Action("Scrolling view", "Tab view settings", "", ""),
            new Action("Search", "Engagement tools", "", ""),
            new Action("Search in editor", "Edit", "Ctrl+S", ""),
            new Action("Search tab names", "Tab", "", ""),
            new Action("Select all", "Edit", "Ctrl+A", ""),
            new Action("Select response view", "Edit", "", ""),
            new Action("Send", "Send", "", ""),
            new Action("Send Repeater request", "Repeater", "Ctrl+Space", ""),
            new Action("Send to Custom scan checks editor", "Send", "", ""),
            new Action("Set introspection query", "API definitions", "", ""),
            new Action("Set legacy introspection query", "API definitions", "", ""),
            new Action("Share collection", "Manage collection", "", ""),
            new Action("Show details in new window", "Audit queue", "", ""),
            new Action("Show insertion points", "Audit", "", ""),
            new Action("Show new history window", "Window", "", ""),
            new Action("To this IP address", "Don't intercept responses", "", ""),
            new Action("Toggle between last-used body encodings", "Edit", "", ""),
            new Action("Toggle confidence", "Issue rating", "", ""),
            new Action("Toggle display non-printable characters", "Edit", "", ""),
            new Action("Toggle hide uninteresting headers", "Edit", "", ""),
            new Action("Toggle interception on/off", "Intercept", "Ctrl+T", ""),
            new Action("Toggle line wrapping", "Edit", "", ""),
            new Action("Toggle live URL-encoding", "Edit", "", ""),
            new Action("Toggle prettify", "Edit", "", ""),
            new Action("Toggle severity", "Issue rating", "", ""),
            new Action("Toggle side panel", "Open", "", ""),
            new Action("Toggle tab view", "Tab view settings", "", ""),
            new Action("Toggle task execution", "Scan", "", ""),
            new Action("Undo", "Edit", "Ctrl+Z", ""),
            new Action("Ungroup tabs", "Group management", "", ""),
            new Action("URL-decode", "Edit", "Ctrl+Shift+U", ""),
            new Action("URL-encode all characters", "Edit", "", ""),
            new Action("URL-encode all characters (Unicode)", "Edit", "", ""),
            new Action("URL-encode key characters", "Edit", "Ctrl+U", ""),
            new Action("URL-encode key characters (Unicode)", "Edit", "", ""),
            new Action("Verified", "Issue rating", "", ""),
            new Action("With this content type", "Don't intercept responses", "", ""),
            new Action("With this response code", "Don't intercept responses", "", ""),
            new Action("Wrapped view", "Tab view settings", "", ""));

    public static String key(Action a) { return "hotkey." + a.name(); }

    /** The hotkey an action is bound to, as text such as Ctrl+Shift+B; empty for none. */
    public static String binding(Settings s, Action a) { return s == null ? a.def() : s.get(key(a), a.def()); }

    /** The hotkey bound to the action of this name; empty when there is none or no such action. */
    public static String bindingOf(Settings s, String name) {
        for (Action a : ACTIONS) if (a.name().equalsIgnoreCase(name)) return binding(s, a);
        return "";
    }

    /** The keystroke of a binding's text, or null when it has none. */
    public static KeyStroke keyStroke(String binding) {
        if (binding == null || binding.isBlank()) return null;
        String[] parts = binding.split("\\+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length - 1; i++) sb.append(parts[i].toLowerCase(Locale.ROOT)).append(' ');
        String last = parts[parts.length - 1].toUpperCase(Locale.ROOT).replace(' ', '_');
        if (last.equals("BACKSPACE")) last = "BACK_SPACE";
        return KeyStroke.getKeyStroke(sb + last);
    }

    /** A key press as binding text, or null when it is not a hotkey (no Control, or a modifier on its own). */
    public static String text(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_CONTROL || code == KeyEvent.VK_SHIFT || code == KeyEvent.VK_ALT || code == KeyEvent.VK_META
                || code == KeyEvent.VK_ALT_GRAPH || code == KeyEvent.VK_UNDEFINED) return null;
        if (!e.isControlDown() && !e.isMetaDown()) return null;
        return "Ctrl+" + (e.isShiftDown() ? "Shift+" : "") + (e.isAltDown() ? "Alt+" : "") + keyName(code);
    }

    /** The name a key goes by in a binding: the name of its VK_ constant, in sentence case. */
    static String keyName(int code) {
        if (code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z || code >= KeyEvent.VK_0 && code <= KeyEvent.VK_9) return String.valueOf((char) code);
        switch (code) {
            case KeyEvent.VK_BACK_SPACE: return "Backspace";
            case KeyEvent.VK_DELETE: return "Delete";
            case KeyEvent.VK_EQUALS: return "Equals";
            case KeyEvent.VK_MINUS: return "Minus";
            case KeyEvent.VK_PERIOD: return "Period";
            case KeyEvent.VK_COMMA: return "Comma";
            case KeyEvent.VK_SPACE: return "Space";
            case KeyEvent.VK_UP: return "Up";
            case KeyEvent.VK_DOWN: return "Down";
            case KeyEvent.VK_LEFT: return "Left";
            case KeyEvent.VK_RIGHT: return "Right";
            case KeyEvent.VK_ENTER: return "Enter";
            default:
                String n = KeyEvent.getKeyText(code);
                return n.isEmpty() ? "" : n.substring(0, 1).toUpperCase(Locale.ROOT) + n.substring(1).toLowerCase(Locale.ROOT).replace(' ', '_');
        }
    }

    /** The action a hotkey is bound to, or null. */
    public static Action bound(Settings s, String binding) {
        if (binding == null) return null;
        for (Action a : ACTIONS) if (binding.equalsIgnoreCase(binding(s, a))) return a;
        return null;
    }

    private static boolean installed;

    /** Listen for hotkeys in every window of the suite. */
    public static synchronized void install(Settings s, SuiteFrame frame) {
        if (installed) return;
        installed = true;
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (e.getID() != KeyEvent.KEY_PRESSED || e.isConsumed()) return false;
            String pressed = text(e);
            if (pressed == null) return false;
            // A field that is waiting to be told a new hotkey gets the key itself.
            Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (focus instanceof JComponent jc && Boolean.TRUE.equals(jc.getClientProperty(CAPTURING))) return false;
            // In any window without the suite's menu (a modal dialog, a picker)
            // the frame's hotkeys stay out of the way: the key belongs to
            // whatever that window is doing.
            if (focus != null) {
                Window fw = focus instanceof Window pw ? pw : SwingUtilities.getWindowAncestor(focus);
                if (fw != null && fw != frame && !(fw instanceof JFrame mf && mf.getJMenuBar() != null)) return false;
            }
            Action a = bound(s, pressed);
            if (a == null) return false;
            if (!perform(a, focus, frame)) return false;
            e.consume();
            return true;
        });
    }

    /** Set on a component that records key presses as a new binding, so they are not carried out. */
    public static final String CAPTURING = "barfsuite.hotkeys.capturing";

    /** Carry an action out for the component with the focus; false when nothing here can. */
    static boolean perform(Action a, Component focus, SuiteFrame frame) {
        String name = a.name();
        // An action whose key is still its default, and which the focused text
        // component already does with that key, is left to it.
        if (focus instanceof JTextComponent text) {
            String kit = EDITING.get(name);
            if (kit != null) {
                javax.swing.Action act = text.getActionMap().get(kit);
                if (act != null) { act.actionPerformed(new java.awt.event.ActionEvent(text, java.awt.event.ActionEvent.ACTION_PERFORMED, kit)); return true; }
            }
        }
        for (Component c = focus; c != null; c = c.getParent()) {
            if (c instanceof JComponent jc && jc.getClientProperty(MENU) instanceof Supplier<?> menu) {
                Object built;
                try { built = menu.get(); } catch (RuntimeException ex) { built = null; }
                if (built instanceof MenuElement root && click(find(root, name))) return true;
            }
            if (c instanceof Window) break;
        }
        Window w = focus == null ? frame : focus instanceof Window fw ? fw : SwingUtilities.getWindowAncestor(focus);
        if (w instanceof JFrame f && f.getJMenuBar() != null && click(find(f.getJMenuBar(), name))) return true;
        if (frame != null) {
            if (frame.getJMenuBar() != null && w != frame && click(find(frame.getJMenuBar(), name))) return true;
            if (name.startsWith("Go to ") && !name.contains("tab") && !name.contains("item") && !name.contains("paragraph") && !name.contains("word")) {
                String tool = name.substring(6);
                int sub = tool.indexOf(" > ");
                frame.selectTool((sub < 0 ? tool : tool.substring(0, sub)).toLowerCase(java.util.Locale.ROOT));
                frame.toFront();
                return true;
            }
            if (name.equals("Open settings window")) { SettingsDialog.open(frame, frame.context()); return true; }
        }
        return false;
    }

    /** Actions a text component carries out itself, by the name of its editor action. */
    private static final java.util.Map<String, String> EDITING = java.util.Map.ofEntries(
            java.util.Map.entry("Copy", javax.swing.text.DefaultEditorKit.copyAction),
            java.util.Map.entry("Cut", javax.swing.text.DefaultEditorKit.cutAction),
            java.util.Map.entry("Paste", javax.swing.text.DefaultEditorKit.pasteAction),
            java.util.Map.entry("Select all", javax.swing.text.DefaultEditorKit.selectAllAction),
            java.util.Map.entry("Go to next word", javax.swing.text.DefaultEditorKit.nextWordAction),
            java.util.Map.entry("Go to previous word", javax.swing.text.DefaultEditorKit.previousWordAction),
            java.util.Map.entry("Go to next word (with text selection)", javax.swing.text.DefaultEditorKit.selectionNextWordAction),
            java.util.Map.entry("Go to previous word (with text selection)", javax.swing.text.DefaultEditorKit.selectionPreviousWordAction),
            java.util.Map.entry("Go to next paragraph", javax.swing.text.DefaultEditorKit.endParagraphAction),
            java.util.Map.entry("Go to previous paragraph", javax.swing.text.DefaultEditorKit.beginParagraphAction),
            java.util.Map.entry("Go to next paragraph (with text selection)", javax.swing.text.DefaultEditorKit.selectionEndParagraphAction),
            java.util.Map.entry("Go previous paragraph (with selection)", javax.swing.text.DefaultEditorKit.selectionBeginParagraphAction),
            java.util.Map.entry("Delete word", javax.swing.text.DefaultEditorKit.deleteNextWordAction),
            java.util.Map.entry("Backspace word", javax.swing.text.DefaultEditorKit.deletePrevWordAction),
            java.util.Map.entry("Undo", "barfsuite-undo"),
            java.util.Map.entry("Redo", "barfsuite-redo"),
            java.util.Map.entry("Delete line", "barfsuite-delete-line"));

    private static boolean click(JMenuItem item) {
        if (item == null || !item.isEnabled()) return false;
        item.doClick(0);
        return true;
    }

    /** The menu item of this name anywhere under a menu, compared without case or a trailing ellipsis. */
    static JMenuItem find(MenuElement root, String name) {
        String want = plain(name);
        for (MenuElement child : root.getSubElements()) {
            if (child instanceof JMenuItem item && !(child instanceof JMenu)) {
                // An item built from a known action carries its canonical English
                // name; its text alone speaks the interface's language, which in
                // Portuguese never matches the name the binding is stored under.
                Object given = item.getClientProperty(ACTION_NAME);
                String held = given instanceof String s ? s : item.getText();
                if (want.equals(plain(held))) return item;
            }
            JMenuItem deeper = find(child, name);
            if (deeper != null) return deeper;
        }
        return null;
    }

    private static String plain(String s) {
        if (s == null) return "";
        String t = s.strip().toLowerCase(Locale.ROOT);
        while (t.endsWith(".") || t.endsWith("\u2026")) t = t.substring(0, t.length() - 1).stripTrailing();
        return t;
    }
}

# UI message keys (Phases 4–6)

Shared contract between `settings/*.kt` and `messages/AgentSeatsBundle*.properties`.
English follows the IntelliJ conventions: Title Case for buttons, actions, dialog titles and column names; sentence case for labels, messages and descriptions; `…` (U+2026) on actions that open a dialog or start a flow. Portuguese uses sentence case everywhere and the terms the Portuguese IDE uses (Configurações, Conta, Entrar, Sair).

`{0}`, `{1}` are MessageFormat placeholders. Never use the ASCII apostrophe `'` in values; use the typographic `’` (U+2019), which MessageFormat leaves alone.

| Key | English | Portuguese (Brazil) |
|---|---|---|
| settings.displayName | Agent Seats | Agent Seats |
| settings.project.displayName | Agent Seats Project Account | Conta do projeto no Agent Seats |
| settings.profiles.title | Claude accounts | Contas do Claude |
| settings.column.name | Name | Nome |
| settings.column.state | Status | Estado |
| settings.column.method | Sign-In Method | Método de login |
| settings.state.connected | Signed in | Conectado |
| settings.state.disconnected | Signed out | Desconectado |
| settings.state.expired | Sign-in expired | Login expirado |
| settings.state.unknown | Unknown | Desconhecido |
| settings.state.checking | Checking… | Verificando… |
| settings.action.add | Add Account… | Adicionar conta… |
| settings.action.rename | Rename… | Renomear… |
| settings.action.remove | Remove… | Remover… |
| settings.action.login | Sign In… | Entrar… |
| settings.action.logout | Sign Out | Sair |
| settings.action.refresh | Refresh Status | Atualizar estado |
| settings.action.repair | Repair Sharing | Reparar compartilhamento |
| settings.add.title | Add Account | Adicionar conta |
| settings.add.prompt | Account name: | Nome da conta: |
| settings.rename.title | Rename Account | Renomear conta |
| settings.remove.title | Remove Account | Remover conta |
| settings.remove.message | Remove the account "{0}" from Agent Seats? | Remover a conta "{0}" do Agent Seats? |
| settings.remove.deleteData | Also delete this account’s data (signs out and deletes its folder) | Apagar também os dados desta conta (sai da conta e apaga a pasta dela) |
| settings.remove.defaultNotAllowed | The default account cannot be removed. | A conta padrão não pode ser removida. |
| settings.name.empty | Enter a name. | Informe um nome. |
| settings.name.tooLong | The name can have at most {0} characters. | O nome pode ter no máximo {0} caracteres. |
| settings.name.invalidChar | The name contains a character that is not allowed. | O nome contém um caractere não permitido. |
| settings.name.duplicate | An account with this name already exists. | Já existe uma conta com esse nome. |
| settings.notShared | These items could not be shared with ~/.claude: {0} | Estes itens não puderam ser compartilhados com ~/.claude: {0} |
| settings.sharing.ok | Sharing is up to date. | O compartilhamento está em dia. |
| settings.autoDefault.label | Default account for the Automatic agent: | Conta padrão do agente Automático: |
| settings.claudePath.label | Claude Code executable: | Executável do Claude Code: |
| settings.claudePath.detect | Detect | Detectar |
| settings.claudePath.found | Claude Code {0} | Claude Code {0} |
| settings.claudePath.notFound | Claude Code was not found. Install it or set the path. | O Claude Code não foi encontrado. Instale-o ou informe o caminho. |
| settings.claudePath.tooOld | Claude Code {0} is too old; version {1} or newer is required. | O Claude Code {0} é antigo demais; é preciso a versão {1} ou mais nova. |
| settings.useIdeMcp | Give the agent the IDE’s MCP tools | Dar ao agente as ferramentas MCP da IDE |
| settings.useIdeMcp.comment | Applies to new chats after the IDE restarts. | Vale para novos chats depois de reiniciar a IDE. |
| login.title | Sign In to Claude: {0} | Entrar no Claude: {0} |
| login.instructions | Complete the sign-in in your browser. If Claude Code asks for a code, paste it below and press Send. | Conclua o login no navegador. Se o Claude Code pedir um código, cole-o abaixo e clique em Enviar. |
| login.input.label | Code: | Código: |
| login.send | Send | Enviar |
| login.copyCommand | Copy Command | Copiar comando |
| login.copyCommand.done | Command copied. Run it in a terminal to sign in manually. | Comando copiado. Execute-o em um terminal para entrar manualmente. |
| login.success | Signed in. | Conectado. |
| login.failed | Sign-in did not finish (exit code {0}). | O login não foi concluído (código de saída {0}). |
| login.timeout | Sign-in timed out after 10 minutes. | O login expirou depois de 10 minutos. |
| logout.failed | Sign-out failed (exit code {0}). | Não foi possível sair (código de saída {0}). |
| project.account.label | Account for this project: | Conta deste projeto: |
| project.account.last | Last used ({0}) | Última usada ({0}) |
| project.account.lastNone | Last used | Última usada |
| project.account.comment | Used by the Automatic agent. Fixed-account agents always use their own account. | Usada pelo agente Automático. Os agentes de conta fixa usam sempre a própria conta. |

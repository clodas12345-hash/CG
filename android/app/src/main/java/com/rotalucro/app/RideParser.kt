package com.rotalucro.app

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

object RideParser {

    private val DURATION_PATTERN = "(?:~\\s*)?(?:(\\d+)\\s*h(?:oras?)?(?:\\s*e?\\s*(\\d+)\\s*(?:min(?:uto)?s?|m)?)?|(\\d+)\\s*min(?:uto)?s?)"

    // Uber e 99: "6 min • 1.2 km", "6 min / 1.2 km", "~4 min — ~1,2 km" ou "1 h e 3 min • 28.5 km"
    private val UBER_PAIR_REGEX = Regex(
        "$DURATION_PATTERN\\s*[•·\\-–—/|]\\s*(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b",
        RegexOption.IGNORE_CASE
    )

    // 99 e Uber popup claro/escuro e Radar: "3 min (0.7 km)", "~4 min (~1,2 km)", "5 minutos (1.3 km)"
    private val NINETY_NINE_POPUP_PAIR_REGEX = Regex(
        "$DURATION_PATTERN\\s*[•·\\-–—/|]?\\s*\\(\\s*(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*\\)",
        RegexOption.IGNORE_CASE
    )

    // 99 lista Solicitações: "(8 min 1,9 km)", "(5 min • 835 m)", "(~4 min • ~1,2 km)", "(5 min / 1,9 km)"
    private val NINETY_NINE_LIST_PAIR_REGEX = Regex(
        "\\(\\s*$DURATION_PATTERN(?:\\s*[•·\\-–—/|,;]\\s*|\\s+)(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*\\)",
        RegexOption.IGNORE_CASE
    )

    // Formatos separados por vírgula ou espaço simples: "3 min, 0.7 km" ou "~4 min ~1,2 km"
    private val SPACE_COMMA_PAIR_REGEX = Regex(
        "$DURATION_PATTERN\\s*[,;]?\\s+(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b",
        RegexOption.IGNORE_CASE
    )

    // Formatos invertidos: "1,2 km • 6 min", "2.5 km (8 min)", "~1,2 km — ~4 min", "1,9 km / 8 min"
    private val REVERSE_PAIR_REGEX = Regex(
        "(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*(?:[•·\\-–—/|,;]|\\(|\\s+)\\s*$DURATION_PATTERN\\s*\\)?",
        RegexOption.IGNORE_CASE
    )

    // Compacto "5m • 1,2 km" / "5m (1,2 km)" / "1,2 km • 5m" (apenas quando pareado explicitamente com km)
    private val COMPACT_M_PAIR_REGEX = Regex(
        "\\b(?:~\\s*)?(\\d{1,3})\\s*m\\s*(?:[•·\\-–—/|]\\s*|\\(\\s*)(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*km\\b\\s*\\)?",
        RegexOption.IGNORE_CASE
    )
    private val REVERSE_COMPACT_M_PAIR_REGEX = Regex(
        "(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*km\\s*[•·\\-–—/|]\\s*(?:~\\s*)?(\\d{1,3})\\s*m\\b",
        RegexOption.IGNORE_CASE
    )

    private val PREFIX_PAIR_CLEAN_REGEX = Regex(
        "^\\s*(?:\\(\\s*$DURATION_PATTERN(?:\\s*[•·\\-–—/|,;]\\s*|\\s+)(?:~\\s*)?\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\)|$DURATION_PATTERN\\s*(?:[•·\\-–—/|]|\\()\\s*(?:~\\s*)?\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\)?|\\(?\\s*(?:~\\s*)?\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\))\\s*",
        RegexOption.IGNORE_CASE
    )

    private val SPLIT_DIST_WITH_ADDR_REGEX = Regex(
        "^\\(?\\s*(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*(?:\\)\\s*|[•·\\-/|]\\s+)(.{4,})$",
        RegexOption.IGNORE_CASE
    )

    private val FARE_REGEX = Regex(
        "(?:R\\$\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?)|(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?)\\s*R\\$)",
        RegexOption.IGNORE_CASE
    )
    private val NINE_NINE_RATE_PER_KM_REGEX = Regex(
        "R\\$\\s*\\d+(?:[.,]\\d+)?\\s*/\\s*km",
        RegexOption.IGNORE_CASE
    )
    private val SPLIT_CENTS_OR_BULLET_REGEX = Regex("^[\\s•·\\-–—|,\\d]*$")

    private val NINE_NINE_BADGE_REGEX = Regex(
        "[\\p{L}\\d\\- ]{2,24}\\s*[·•|/\\-]\\s*(?:dinheiro|cart[ãa]o|pix|pgto|pagamento|app|saldo|voucher|empresa)",
        RegexOption.IGNORE_CASE
    )

    private val NINE_NINE_BADGE_LINE_REGEX = Regex(
        "^\\s*([\\p{L}\\d\\- ]{2,22})\\s*[·•|/\\-]\\s*(?:dinheiro|cart[ãa]o|pix|pgto|pagamento|app|saldo|voucher|empresa)",
        RegexOption.IGNORE_CASE
    )

    private val TIME_WORD_REGEX = Regex("\\b\\d+\\s*(?:min(?:uto)?s?|h(?:ora)?s?)\\b", RegexOption.IGNORE_CASE)
    private val DIST_WORD_REGEX = Regex("\\b\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\b", RegexOption.IGNORE_CASE)
    private val CLOCK_REGEX = Regex("^\\d{1,2}:\\d{2}(?:\\s*[-–]\\s*\\d{1,2}:\\d{2})?$")
    private val DATE_ONLY_REGEX = Regex("^\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?(?:\\s+\\d{1,2}:\\d{2})?$")
    private val PURE_DIST_REGEX = Regex("^[•·●■▪↑↓→\\-~\\s]*\\(?\\s*\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\)?$", RegexOption.IGNORE_CASE)
    private val PURE_DURATION_REGEX = Regex("^[•·●■▪↑↓→\\-~\\s]*$DURATION_PATTERN(?:\\s*[•·\\-])?\\s*\\(?$", RegexOption.IGNORE_CASE)
    private val PURE_DURATION_DOT_REGEX = Regex("^[•·●■▪↑↓→\\-~\\s]*$DURATION_PATTERN\\.?$", RegexOption.IGNORE_CASE)
    private val RELAXED_DIST_LINE_REGEX = Regex(
        "^[•·●■▪↑↓→\\-~\\s]*(?:(?:dist[âa]ncia|a|em)\\s*:?\\s*)?\\(?\\s*(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*\\)?(?:\\s*(?:de\\s+(?:dist[âa]ncia|viagem|voc[êe]|percurso)|at[ée]\\s+(?:o\\s+local|voc[êe]|embarque)|\\.))?$",
        RegexOption.IGNORE_CASE
    )
    private val RELAXED_DURATION_LINE_REGEX = Regex(
        "^[•·●■▪↑↓→\\-~\\s]*(?:(?:embarque|viagem|dura[çc][ãa]o|tempo|a|em)\\s*(?:em|:)?\\s*)?$DURATION_PATTERN(?:\\s*(?:at[ée]\\s+(?:o\\s+local|voc[êe]|embarque)|de\\s+(?:viagem|voc[êe]|percurso)|[•·\\-.]))?\\s*\\(?$",
        RegexOption.IGNORE_CASE
    )
    private val RATING_ONLY_REGEX = Regex("^(?:[★⭐]\\s*)?[1-5][.,]\\d{1,2}(?:\\s*\\([\\d.,]+\\))?(?:\\s*[·•]\\s*\\+?\\d+\\s*corridas?)?$", RegexOption.IGNORE_CASE)
    private val PARADA_ONLY_REGEX = Regex("^(?:\\d+\\s+)?paradas?$", RegexOption.IGNORE_CASE)
    private val LEADING_BULLET_REGEX = Regex("^[•·●■▪▸►→»\\)\\-–—,:;\\s]+")
    private val TRAILING_COUNTRY_REGEX = Regex("\\s*[,\\-·/]?\\s*brasil\\s*$", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCT_REGEX = Regex("[\\s,\\-–—·•;:]+$")

    // Logradouros reais (usados para evitar interromper continuações com "Vila Medeiros", "Jardim ...", "Parque ...")
    private val THOROUGHFARE_PREFIX_REGEX = Regex(
        "^(?:rua|r\\.|r|av\\.?|avenida|al\\.?|alameda|" +
            "rod\\.?|rodovia|est\\.?|estrada|trav\\.?|travessa|tv\\.?|viaduto|largo|viela|beco|" +
            "ladeira|marginal|anel vi[aá]rio|ponte|t[uú]nel)\\s+",
        RegexOption.IGNORE_CASE
    )

    private val STREET_PREFIX_REGEX = Regex(
        "^(?:rua|r\\.|r|av\\.?|avenida|al\\.?|alameda|praça|praca|pç\\.?|pça\\.?|pca\\.?|" +
            "rod\\.?|rodovia|est\\.?|estrada|trav\\.?|travessa|tv\\.?|viaduto|largo|viela|beco|" +
            "ladeira|cond\\.?|condomínio|condominio|residencial|jardim|jd\\.?|vila|vl\\.?|" +
            "parque|pq\\.?|terminal|aeroporto|shopping|hospital|estação|estacao|metrô|metro|" +
            "praia|quadra|qd\\.?|lote|lt\\.?|bloco|bl\\.?|conj\\.?|conjunto|setor|acesso|" +
            "marginal|anel viário|anel viario|ponte|túnel|tunel)\\s+",
        RegexOption.IGNORE_CASE
    )

    private val EXPLICIT_OFFER_ACTION_KEYWORDS = listOf(
        "aceitar",
        "recusar",
        "selecionar",
        "corresponder",
        "tenho interesse",
        "ofertar",
        "escolher",
        "solicitações",
        "solicitacoes",
        "escolha uma",
        "parada(s)"
    )

    private val STOP_ADDRESS_SCAN_KEYWORDS = listOf(
        "aceitar",
        "recusar",
        "selecionar",
        "corresponder",
        "tenho interesse",
        "ofertar",
        "escolher",
        "confirmar",
        "cancelar",
        "ofereça sua tarifa",
        "ofereca sua tarifa",
        "aceitar por",
        "fechar"
    )

    private val IDLE_SCREEN_MARKERS = listOf(
        "próxima viagem",
        "proxima viagem",
        "preço dinâmico mínimo",
        "preco dinamico minimo",
        "hoje, mais tarde",
        "amanhã, mais tarde",
        "amanha, mais tarde",
        "ganhos de hoje",
        "ganhos do dia",
        "ganhos desta semana",
        "valor da última corrida",
        "valor da ultima corrida",
        "ver central de ganhos",
        "central de ganhos",
        "taxa99",
        "recompensas",
        "garantidos",
        "finalize ",
        "por solicitação",
        "por solicitacao",
        "área de serviço",
        "area de servico",
        "começa amanhã",
        "comeca amanha",
        "começa hoje",
        "comeca hoje",
        "acelera 99",
        "escolha suas recompensas",
        "cancelar cadastro",
        "extra/corrida",
        "período de vigência",
        "periodo de vigencia",
        "campanhas",
        "a demanda em sua área",
        "a demanda em sua area",
        "ainda buscando solicitações",
        "ainda buscando solicitacoes",
        "mapa de chamadas",
        "solicitação(ões)",
        "solicitacao(oes)",
        "home_daily_income",
        "home_dash_board",
        "painel",
        "buscando",
        "conectar",
        "desconectar",
        "última viagem",
        "ultima viagem",
        "você está online",
        "voce esta online",
        "você está offline",
        "voce esta offline",
        "você está conectado",
        "voce esta conectado",
        "procurando viagens",
        "radar de viagens",
        "meu painel",
        "99 abastece",
        "99abastece",
        "desconto em combust"
    )

    private val NOISE_CONTAINS = listOf(
        "tarifa base",
        "incluído",
        "incluido",
        "incluída",
        "incluida",
        "para retirada",
        "/km",
        "/hr",
        "/min",
        "/h ",
        "/h est",
        "est. de",
        "espera média",
        "espera media",
        "viagem longa",
        "mais de 45",
        "corridas",
        "cartão verif",
        "cartao verif",
        "perfil premium",
        "pgto. no app",
        "prioritário",
        "prioritario",
        "escolha uma",
        "solicitações",
        "solicitacoes",
        "km até o embarque",
        "km ate o embarque",
        "isso é tudo",
        "isso e tudo",
        "parada(s)",
        "com parada",
        "cpf e cartão",
        "cpf e cartao",
        "cpf verif",
        "dinâmica incl",
        "dinamica incl",
        "isso é tudo por enquanto",
        "isso e tudo por enquanto",
        "tenho interesse",
        "selecionar",
        "corresponder",
        "escolher",
        "aceitar",
        "recusar",
        "ofertar",
        "confirmar",
        "verificado",
        "chegue antes",
        "electric-pro",
        "▲ ir",
        "pedido de viagem",
        "ofereça sua tarifa",
        "ofereca sua tarifa",
        "aceitar por",
        "fechar",
        "não afeta a ta",
        "nao afeta a ta",
        "negocia · pgto",
        "negocia",
        "pgto no app",
        "pagamento no app"
    )

    private val ADDRESS_EXACT_NOISE = setOf(
        "hoje", "amanhã", "amanha", "ontem", "agora", "mais tarde",
        "offline", "online", "conectado", "desconectado", "aguardando",
        "radar", "ganhos", "saldo", "carteira", "ajuda", "conta",
        "detalhes", "histórico", "historico", "configurações", "configuracoes",
        "segurança", "seguranca", "início", "inicio", "embarque", "destino",
        "ponto de embarque", "ponto de destino", "parada", "paradas",
        "uber", "uber →", "uberx", "uber x", "priority", "exclusivo",
        "comfort", "black", "green", "pop", "plus", "99pop", "99plus",
        "prioritário", "prioritario", "valor",
        "plus · dinheiro", "pop · dinheiro", "plus · cartão", "pop · cartão",
        "plus · cartao", "pop · cartao", "plus · pgto. no app", "pop · pgto. no app",
        "dinheiro", "cartão", "cartao", "pix", "fechar", "pedido de viagem",
        "negocia", "negocia · pgto. no app", "não afeta a ta", "nao afeta a ta",
        "99moto", "moto", "99entrega", "entrega", "99táxi", "99taxi", "táxi", "taxi",
        "99mulher", "mulher", "executivo", "conforto", "pgto no app", "pagamento no app",
        "→", "»", "1", "a", "b", "x", "×", "✕", "✖"
    )

    private val ADDRESS_UI_PHRASE_CONTAINS = listOf(
        "hoje, mais tarde",
        "amanhã, mais tarde",
        "amanha, mais tarde",
        "mais tarde",
        "última viagem",
        "ultima viagem",
        "ganhos de hoje",
        "ganhos do dia",
        "ganhos semanais",
        "saldo atual",
        "preço dinâmico",
        "preco dinamico",
        "você está",
        "voce esta",
        "procurando viag",
        "buscando viag",
        "radar de",
        "oportunidade",
        "promoção",
        "promocao",
        "missão",
        "missao",
        "ponto extra",
        "taxa de",
        "bônus",
        "bonus",
        "pgto",
        "para retirada",
        "incluída para",
        "incluida para",
        "avaliação",
        "avaliacao",
        "nota do",
        "próxima viagem",
        "proxima viagem",
        "espera média",
        "espera media",
        "viagem longa",
        "chegue antes",
        "est. de",
        "tarifa base",
        "dinâmica incl",
        "dinamica incl",
        "cpf e cartão",
        "cpf e cartao",
        "cartão verif",
        "cartao verif",
        "perfil premium",
        "verificado",
        "isso é tudo",
        "isso e tudo",
        "escolha uma",
        "solicitações",
        "solicitacoes",
        "tempo estimado",
        "distância estimada",
        "distancia estimada",
        "aceitar corrida",
        "recusar corrida",
        "toque para",
        "arraste para",
        "clique para",
        "deslize para",
        "iniciar viagem",
        "finalizar viagem",
        "meu painel",
        "ver detalhes",
        "mais detalhes",
        "sem corridas",
        "aguardando"
    )

    private data class PairOccurrence(
        val lineIndex: Int,
        val mins: Int,
        val km: Double,
        val sameLineRemainder: String
    )

    private data class FareOccurrence(
        val lineIndex: Int,
        val value: Double
    )

    private val OFFER_BUTTON_REGEX = Regex(
        "^\\s*(?:aceitar|aceita|aceito|escolher|pegar|corresponder|combinar|match|selecionar|confirmar|confirma|tenho\\s+interesse|tem\\s+interesse|solicitar|ofertar|oferecer|enviar\\s+oferta|recusar|rejeitar|(?:deslize|deslizar|arraste|arrastar|toque|tocar)\\s+para\\s+aceitar)" +
            "(?:\\s+(?:corrida|viagem|agora|oferta|pedido|tarifa|(?:por\\s+)?R\\$\\s*[\\d.,]+|[·•\\-–—]?\\s*\\(?\\d+(?::\\d+)?\\s*s?\\)?))*\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val OFFER_BUTTON_CONTAINS_REGEX = Regex(
        "\\b(?:tenho\\s+interesse|tem\\s+interesse|estou\\s+interessad[oa]|aceitar|aceita|escolher|pegar|corresponder|combinar|confirmar|selecionar|solicitar|ofertar|enviar\\s+oferta|match|toc(?:ar|que)\\s+para\\s+aceitar|desliz(?:e|ar)\\s+para\\s+aceitar|arrast(?:e|ar)\\s+para\\s+aceitar)\\b",
        RegexOption.IGNORE_CASE
    )

    private val OFFER_BUTTON_FALSE_POSITIVE_REGEX = Regex(
        "\\b(?:n[ãa]o\\s+aceitar|termos|pol[íi]tica|privacidade|cancelar\\s+viagem|cancelar\\s+corrida|cancelamento|finalizar|concluir|cookie)\\b",
        RegexOption.IGNORE_CASE
    )

    private val ACCEPT_OR_PICK_CTA_REGEX = Regex(
        "\\b(?:aceitar|aceita|aceito|escolher|pegar\\s+(?:corrida|viagem)|corresponder|combinar|tenho\\s+interesse|tem\\s+interesse|ofertar|enviar\\s+oferta|desliz(?:e|ar)\\s+para\\s+aceitar|toc(?:ar|que)\\s+para\\s+aceitar|arrast(?:e|ar)\\s+para\\s+aceitar)\\b",
        RegexOption.IGNORE_CASE
    )

    private val IN_TRIP_BLOCK_KEYWORDS = listOf(
        "cancelar viagem",
        "cancelar corrida",
        "iniciar viagem",
        "iniciar corrida",
        "finalizar viagem",
        "concluir viagem",
        "aguardando passageiro",
        "cheguei ao local",
        "cheguei no local",
        // Navegação curva a curva (ex.: tela ativa da Uber com valor acumulado do dia no topo)
        "vire à",
        "vire a ",
        "mantenha-se",
        "siga na ",
        "siga pela ",
        "continue na ",
        "continue pela ",
        "pegue a saída",
        "pegue a saida",
        "na rotatória",
        "na rotatoria",
        "faça o retorno",
        "faca o retorno",
        "destino à direita",
        "destino a direita",
        "destino à esquerda",
        "destino a esquerda",
        "chegando ao destino",
        "para avenida ",
        "para rua ",
        "para rodovia ",
        "para estrada ",
        "para marginal ",
        "para alameda ",
        "parking lot"
    )

    private val DAILY_EARNINGS_SCREEN_BLOCK_KEYWORDS = listOf(
        "ganhos de hoje",
        "ganhos do dia",
        "ganho do dia",
        "ganhos acumulados",
        "valor acumulado",
        "acumulado do dia",
        "total do dia",
        "faturamento do dia",
        "resumo de ganhos",
        "detalhes dos ganhos",
        "atividade de ganhos",
        "ganhos semanais",
        "ganhos da semana",
        "ganhos totais",
        "meus ganhos",
        "meta diária",
        "meta diaria",
        "meta semanal",
        "horas online",
        "tempo online",
        "corridas concluídas",
        "corridas concluidas",
        "valor recebido",
        "total recebido",
        "saldo disponível",
        "saldo disponivel",
        "última viagem",
        "ultima viagem",
        "valor da última corrida",
        "valor da ultima corrida",
        "ganhos desta semana",
        "ver central de ganhos",
        "central de ganhos",
        "taxa99",
        "/km (hoje)",
        "(solicitação) dia",
        "(solicitacao) dia",
        "recompensas",
        "por solicitação",
        "por solicitacao",
        "área de serviço",
        "area de servico",
        "garantidos",
        "finalize ",
        "começa amanhã",
        "comeca amanha",
        "começa hoje",
        "comeca hoje",
        "acelera 99",
        "escolha suas recompensas",
        "extra/corrida",
        "período de vigência",
        "periodo de vigencia",
        "campanhas",
        "a demanda em sua área",
        "a demanda em sua area",
        "ainda buscando solicitações",
        "ainda buscando solicitacoes",
        "mapa de chamadas",
        "solicitação(ões)",
        "solicitacao(oes)",
        "home_daily_income",
        "home_dash_board",
        "procurando viagens",
        "você está online",
        "voce esta online",
        "você está offline",
        "voce esta offline",
        "você está conectado",
        "voce esta conectado",
        "meu painel"
    )

    private fun isOfferButtonText(raw: String?): Boolean {
        val text = raw?.trim() ?: return false
        if (text.isEmpty() || text.length > 140) return false
        if (OFFER_BUTTON_REGEX.matches(text)) return true
        return OFFER_BUTTON_CONTAINS_REGEX.containsMatchIn(text) &&
            !OFFER_BUTTON_FALSE_POSITIVE_REGEX.containsMatchIn(text)
    }

    private fun isAcceptOrPickButtonText(raw: String?): Boolean {
        val text = raw?.trim() ?: return false
        if (text.isEmpty() || text.length > 100) return false
        return ACCEPT_OR_PICK_CTA_REGEX.containsMatchIn(text) &&
            !OFFER_BUTTON_FALSE_POSITIVE_REGEX.containsMatchIn(text)
    }

    private val FARE_SKIP_LINE_CONTAINS = listOf(
        "tarifa base",
        "taxa de parada",
        "tarifa dinâmica",
        "tarifa dinamica",
        "est. de",
        "para retirada",
        "ganhos de hoje",
        "ganhos do dia",
        "ganho do dia",
        "ganhos semanais",
        "ganhos da semana",
        "ganhos totais",
        "meus ganhos",
        "resumo de ganhos",
        "detalhes dos ganhos",
        "ganhos acumulados",
        "valor acumulado",
        "acumulado do dia",
        "acumulado",
        "total do dia",
        "faturamento do dia",
        "total de ganhos",
        "valor recebido",
        "total recebido",
        "faturamento",
        "receita",
        "saldo atual",
        "saldo disponível",
        "saldo disponivel",
        "na carteira",
        "carteira digital",
        "gorjeta recebida",
        "meta diária",
        "meta diaria",
        "meta semanal",
        "horas online",
        "tempo online",
        "última viagem",
        "ultima viagem",
        "promoção",
        "promocao",
        "missão",
        "missao",
        "a mais por",
        "99 abastece",
        "99abastece",
        "posto de serviço",
        "posto de servico",
        "combustível",
        "combustivel",
        "hoje, mais tarde",
        "amanhã, mais tarde",
        "amanha, mais tarde",
        "bônus",
        "bonus",
        "gorjeta",
        "pedágio",
        "pedagio",
        "desconto",
        "cupom",
        "reembolso",
        "incentivo",
        "taxa de",
        "valor extra",
        "ganho extra"
    )

    private val EARNINGS_PILL_ARROW_REGEX = Regex(
        "^\\s*R\\$\\s*[\\d.,]+\\s*(?:[▾▼⌄↓]|\\s+[vV])\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val EARNINGS_AMOUNT_ONLY_REGEX = Regex("^\\d{1,3}(?:\\.\\d{3})*,\\d{2}$")

    // IDs estritamente não-oferta (seguros para suprimir em qualquer posição)
    private val STRICT_EARNINGS_ID_KEYWORDS = listOf(
        "today_earn", "daily_earn", "header_earn", "money_pill",
        "ganhos_hoje", "ganhos_dia", "valor_acumulado", "acumulado",
        "wallet", "balance", "saldo_atual", "valor_recebido",
        "abastece", "fuel", "missao", "missão", "quest", "mission"
    )

    // Palavras amplas que só devem bloquear valores quando estiverem na faixa superior (pílula do dia)
    private val TOP_BAND_EARNINGS_ID_OR_DESC_KEYWORDS = listOf(
        "today_earn", "daily_earn", "header_earn", "money_pill", "earn",
        "ganho", "acumul", "daily", "today", "recebido", "faturamento", "revenue", "payout",
        "wallet", "balance", "saldo atual", "valor recebido",
        "abastece", "fuel", "missao", "missão", "quest", "mission"
    )

    private val TOP_PILL_OFFER_SAFE_KEYWORDS = listOf(
        "aceitar", "recusar", "min", "km", "/km", "exclusivo",
        "uberx", "uber x", "negocia", "solicitações", "solicitacoes", "escolher",
        "99pop", "99moto", "99plus", "99turbo", "99poupa", "dinheiro", "cartão", "cartao", "pix", "tarifa"
    )

    private val FARE_NEXT_LINE_SKIP = listOf(
        "/km",
        "/hr",
        "/h",
        "/min",
        "para retirada",
        "tarifa base",
        "taxa de parada",
        "incluído para",
        "incluido para",
        "incluída para",
        "incluida para",
        "de dinâmica",
        "de dinamica",
        "na tarifa base",
        "ganhos de hoje",
        "ganhos do dia",
        "saldo atual"
    )

    private val INVISIBLE_BIDI_REGEX = Regex("[\\u00AD\\u034F\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060\\u2066-\\u2069\\uFEFF]")

    private fun normalizeSpaces(input: String): String {
        return input
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace('\u2007', ' ')
            .replace(INVISIBLE_BIDI_REGEX, "")
            .replace('\t', ' ')
            .trim()
    }

    private fun parseFareValue(raw: String): Double? {
        val cleaned = raw.trim()
        val normalized = when {
            cleaned.contains(".") && cleaned.contains(",") ->
                cleaned.replace(".", "").replace(",", ".")
            cleaned.contains(",") ->
                cleaned.replace(",", ".")
            else -> cleaned
        }
        return normalized.toDoubleOrNull()
    }

    private fun appendNormalizedLines(raw: CharSequence?, seenOnNode: MutableSet<String>, out: MutableList<String>) {
        val normalized = raw?.toString()?.let { normalizeSpaces(it) } ?: return
        if (normalized.isEmpty()) return
        if (!seenOnNode.add(normalized)) return
        val splitLines = normalized.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        splitLines.forEach { out.add(it) }
        // Se um botão da 99 vier com quebra de linha ("Deslize\npara aceitar" ou "Aceitar\nR$ 18,50"), preserva também a forma junta
        if (splitLines.size >= 2 && normalized.length <= 72) {
            val joinedBtn = splitLines.joinToString(" ")
            if (isOfferButtonText(joinedBtn)) {
                out.add(joinedBtn)
            }
        }
    }

    private fun isTopEarningsOrNonOfferNode(
        node: AccessibilityNodeInfo,
        rawText: String,
        rawDesc: String,
        windowBounds: Rect?
    ): Boolean {
        if (rawText.isEmpty() && rawDesc.isEmpty()) return false
        val combined = if (rawDesc.isEmpty()) rawText else if (rawText.isEmpty()) rawDesc else "$rawText $rawDesc"
        val combinedLower = combined.lowercase()

        // Ignora pílula de ganhos com seta dropdown ("R$ 67,05 ▾", "R$184,89 ▾")
        if (EARNINGS_PILL_ARROW_REGEX.matches(rawText) || EARNINGS_PILL_ARROW_REGEX.matches(rawDesc)) {
            return true
        }

        if (combinedLower.contains("valor recebido") ||
            combinedLower.contains("valor acumulado") ||
            combinedLower.contains("acumulado do dia") ||
            combinedLower.contains("ganhos de hoje") ||
            combinedLower.contains("ganhos do dia") ||
            combinedLower.contains("ganho do dia") ||
            combinedLower.contains("ganhos acumulados") ||
            combinedLower.contains("total do dia") ||
            combinedLower.contains("99 abastece") ||
            combinedLower.contains("99abastece") ||
            combinedLower.contains("posto de serviço") ||
            combinedLower.contains("posto de servico")
        ) {
            return true
        }

        // Só faz chamadas IPC extras (viewId / bounds / parent) em nós que realmente contêm valor monetário!
        val hasCurrency = combinedLower.contains("r$") || EARNINGS_AMOUNT_ONLY_REGEX.matches(rawText)
        if (!hasCurrency) return false

        val isRealOfferText = TOP_PILL_OFFER_SAFE_KEYWORDS.any { combinedLower.contains(it) }
        val viewId = try { node.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        if (!isRealOfferText && viewId.isNotEmpty() && STRICT_EARNINGS_ID_KEYWORDS.any { viewId.contains(it) }) {
            return true
        }

        // Bloqueia o campo de valor acumulado do dia no topo da janela da Uber/99/InDrive (ex.: "R$ 252,44 ▾")
        // em celular, tablet em paisagem e tela dividida 1/2/3 partes (nunca bloqueia cards/popups reais de oferta).
        var inTopPillZone = false
        if (!isRealOfferText &&
            rawText.length <= 24 &&
            windowBounds != null &&
            windowBounds.width() > 100 &&
            windowBounds.height() >= 600
        ) {
            val rect = Rect()
            try {
                node.getBoundsInScreen(rect)
            } catch (_: Throwable) {
            }
            if (rect.width() > 0 && rect.height() > 0) {
                val topZoneBottom = windowBounds.top + (windowBounds.height() * 0.135f)
                val maxPillHeight = windowBounds.height() * 0.095f
                val maxPillWidth = windowBounds.width() * 0.55f
                if (rect.centerY() <= topZoneBottom && rect.height() <= maxPillHeight && rect.width() <= maxPillWidth) {
                    inTopPillZone = true
                    if (viewId.isNotEmpty() && TOP_BAND_EARNINGS_ID_OR_DESC_KEYWORDS.any { viewId.contains(it) }) {
                        return true
                    }
                    val parent = try { node.parent } catch (_: Throwable) { null }
                    val grandParent = try { parent?.parent } catch (_: Throwable) { null }
                    val parentCombined = buildString {
                        if (parent != null) {
                            append(try { parent.text?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" })
                            append(' ')
                            append(try { parent.contentDescription?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" })
                            append(' ')
                            append(try { parent.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" })
                        }
                        if (grandParent != null && (try { parent?.childCount ?: 9 } catch (_: Throwable) { 9 }) <= 3) {
                            append(' ')
                            append(try { grandParent.contentDescription?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" })
                            append(' ')
                            append(try { grandParent.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" })
                        }
                    }
                    val parentLooksLikeEarnings = parentCombined.isNotBlank() &&
                        TOP_BAND_EARNINGS_ID_OR_DESC_KEYWORDS.any { parentCombined.contains(it) }
                    if (parentLooksLikeEarnings) {
                        return true
                    }
                    val parentLooksLikeOffer = parentCombined.isNotBlank() && (
                        parentCombined.contains("solicita") ||
                            parentCombined.contains("aceitar") ||
                            parentCombined.contains("escolher") ||
                            parentCombined.contains("pop") ||
                            parentCombined.contains("plus") ||
                            parentCombined.contains("negocia") ||
                            parentCombined.contains("tarifa") ||
                            parentCombined.contains("corrida") ||
                            parentCombined.contains("viagem") ||
                            parentCombined.contains("embarque") ||
                            parentCombined.contains("destino") ||
                            parentCombined.contains("min") ||
                            parentCombined.contains("km")
                        )
                    if (!parentLooksLikeOffer) {
                        return true
                    }
                }
            }
        }

        // Checa também o pai imediato com keywords estritas (nunca bloqueia R$ de oferta com viewId genérico tipo "earn" no meio da tela)
        val parent = try { node.parent } catch (_: Throwable) { null }
        if (parent != null && !isRealOfferText) {
            val pId = try { parent.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" }
            val pDesc = try { parent.contentDescription?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
            val keywords = if (inTopPillZone) TOP_BAND_EARNINGS_ID_OR_DESC_KEYWORDS else STRICT_EARNINGS_ID_KEYWORDS
            if ((pId.isNotEmpty() && keywords.any { pId.contains(it) }) ||
                STRICT_EARNINGS_ID_KEYWORDS.any { pDesc.contains(it) }
            ) {
                return true
            }
        }
        return false
    }

    private fun isSystemBarNode(node: AccessibilityNodeInfo): Boolean {
        val pkg = try { node.packageName?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        if (pkg == "com.android.systemui") return true
        val viewId = try { node.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        return viewId == "android:id/statusBarBackground" ||
            viewId == "android:id/navigationBarBackground" ||
            viewId.endsWith("statusbarbackground") ||
            viewId.endsWith("navigationbarbackground")
    }

    private fun isLikelyMapSubtree(node: AccessibilityNodeInfo, childCount: Int): Boolean {
        if (childCount < 10) return false
        val desc = try { node.contentDescription?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        if (desc.contains("mapa do google") || desc.contains("google map") || desc == "mapa" || desc == "map") {
            return true
        }
        val viewId = try { node.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        // IMPORTANTE (99): não bloqueia "map_container" / "mapfragment", pois a 99 aninha o card/botão de corrida dentro dele!
        if (viewId.contains("mapview") ||
            viewId.contains("map_view") ||
            viewId.contains("google_map") ||
            viewId.contains("didi_map") ||
            viewId.contains("mapbox")
        ) {
            return childCount >= 14
        }
        val cls = try { node.className?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        return (cls.contains("mapview") || cls.contains("glsurfaceview")) && childCount >= 12
    }

    private fun isScrollableListContainer(node: AccessibilityNodeInfo): Boolean {
        val cls = try { node.className?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        return cls.contains("recyclerview") ||
            cls.contains("listview") ||
            cls.contains("scrollview") ||
            cls.contains("viewpager")
    }

    private fun isOverlayLayerContainer(node: AccessibilityNodeInfo): Boolean {
        if (isScrollableListContainer(node)) return false
        val viewId = try { node.viewIdResourceName?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        if (viewId.contains("mapview") ||
            viewId.contains("map_view") ||
            viewId.contains("google_map") ||
            viewId.contains("didi_map") ||
            viewId.contains("mapbox")
        ) {
            return false
        }
        val cls = try { node.className?.toString()?.lowercase().orEmpty() } catch (_: Throwable) { "" }
        return cls.endsWith("framelayout") ||
            cls.endsWith("coordinatorlayout") ||
            cls.endsWith("relativelayout") ||
            cls.endsWith("constraintlayout") ||
            cls.endsWith("linearlayout") ||
            cls.endsWith("drawerlayout") ||
            cls.contains("composeview")
    }

    private fun hasDirectTextChildren(node: AccessibilityNodeInfo, childCount: Int): Boolean {
        val limit = minOf(childCount, 8)
        for (i in 0 until limit) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            val t = try { child.text } catch (_: Throwable) { null }
            val d = try { child.contentDescription } catch (_: Throwable) { null }
            if (!t.isNullOrBlank() || !d.isNullOrBlank()) return true
        }
        return false
    }

    private fun describeNodeForDiag(node: AccessibilityNodeInfo, childCount: Int): String {
        val viewId = try { node.viewIdResourceName?.substringAfterLast("/")?.take(28).orEmpty() } catch (_: Throwable) { "" }
        val cls = try { node.className?.toString()?.substringAfterLast(".")?.take(24).orEmpty() } catch (_: Throwable) { "" }
        val label = when {
            viewId.isNotEmpty() && cls.isNotEmpty() -> "$cls#$viewId"
            viewId.isNotEmpty() -> "#$viewId"
            cls.isNotEmpty() -> cls
            else -> "node"
        }
        return "$label($childCount)"
    }

    private fun compactTextsPreview(lines: List<String>, maxItems: Int = 6, maxTotalChars: Int = 140): String {
        if (lines.isEmpty()) return "[]"
        val sample = if (lines.size <= maxItems) {
            lines
        } else {
            val head = lines.take(maxItems - 2)
            val tail = lines.takeLast(2)
            head + listOf("...") + tail
        }
        return sample.joinToString(" | ") { it.replace("\n", " ").take(26) }.take(maxTotalChars)
    }

    fun build99TreeDiagnosticDump(
        root: AccessibilityNodeInfo?,
        windowId: Int,
        winType: Int,
        pkg: String,
        bounds: Rect,
        isActive: Boolean,
        isFocused: Boolean,
        layer: Int,
        maxVisited: Int = 120,
        maxDepth: Int = 12
    ): String {
        if (root == null) {
            return "winId=$windowId type=$winType pkg=$pkg active=$isActive focused=$isFocused layer=$layer " +
                "bounds=${bounds.left},${bounds.top}-${bounds.right},${bounds.bottom} root=null"
        }
        val rootCls = try { root.className?.toString()?.substringAfterLast(".").orEmpty().ifEmpty { "?" } } catch (_: Throwable) { "?" }
        val rootChildren = try { root.childCount } catch (_: Throwable) { -1 }
        val classCounts = LinkedHashMap<String, Int>()
        val samples = mutableListOf<String>()
        var visited = 0
        var withText = 0
        var withDesc = 0
        var withViewId = 0
        var withPaneTitle = 0
        var withStateDesc = 0
        var withHint = 0
        var truncated = false

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            if (visited >= maxVisited || depth > maxDepth) {
                truncated = true
                return
            }
            visited++
            val cls = try {
                node.className?.toString()?.substringAfterLast(".")?.take(22).orEmpty().ifEmpty { "?" }
            } catch (_: Throwable) { "?" }
            classCounts[cls] = (classCounts[cls] ?: 0) + 1

            val txt = try { node.text?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            val desc = try { node.contentDescription?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            val vid = try { node.viewIdResourceName?.substringAfterLast("/")?.trim().orEmpty() } catch (_: Throwable) { "" }
            val pane = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try { node.paneTitle?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            } else ""
            val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try { node.stateDescription?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            } else ""
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { node.hintText?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            } else ""

            if (txt.isNotEmpty()) withText++
            if (desc.isNotEmpty()) withDesc++
            if (vid.isNotEmpty()) withViewId++
            if (pane.isNotEmpty()) withPaneTitle++
            if (stateDesc.isNotEmpty()) withStateDesc++
            if (hint.isNotEmpty()) withHint++

            if (samples.size < 10) {
                val entry = buildString {
                    if (txt.isNotEmpty()) append("t=").append(txt.replace("\n", " ").take(24))
                    if (desc.isNotEmpty()) {
                        if (isNotEmpty()) append(" ")
                        append("d=").append(desc.replace("\n", " ").take(24))
                    }
                    if (stateDesc.isNotEmpty()) {
                        if (isNotEmpty()) append(" ")
                        append("s=").append(stateDesc.replace("\n", " ").take(18))
                    }
                    if (hint.isNotEmpty()) {
                        if (isNotEmpty()) append(" ")
                        append("h=").append(hint.replace("\n", " ").take(18))
                    }
                    if (pane.isNotEmpty()) {
                        if (isNotEmpty()) append(" ")
                        append("p=").append(pane.replace("\n", " ").take(18))
                    }
                    if (isNotEmpty() && vid.isNotEmpty()) {
                        append("#").append(vid.take(18))
                    }
                }
                if (entry.isNotEmpty()) {
                    samples.add("$cls[$entry]")
                }
            }

            val count = try { node.childCount } catch (_: Throwable) { 0 }
            for (i in 0 until count) {
                if (visited >= maxVisited) {
                    truncated = true
                    break
                }
                val child = try { node.getChild(i) } catch (_: Throwable) { null }
                walk(child, depth + 1)
            }
        }

        walk(root, 0)
        val topClasses = classCounts.entries
            .sortedByDescending { it.value }
            .take(6)
            .joinToString(",") { "${it.key}:${it.value}" }
        val sampleText = if (samples.isEmpty()) "(nenhum)" else samples.joinToString(" | ")
        return "winId=$windowId type=$winType pkg=$pkg active=$isActive focused=$isFocused layer=$layer " +
            "bounds=${bounds.left},${bounds.top}-${bounds.right},${bounds.bottom} " +
            "root=$rootCls(ch=$rootChildren) visited=$visited${if (truncated) "+" else ""} " +
            "attrs(t=$withText,d=$withDesc,id=$withViewId,p=$withPaneTitle,s=$withStateDesc,h=$withHint) " +
            "classes=[$topClasses] samples=[$sampleText]"
    }

    fun collectNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int = 0,
        windowBounds: Rect? = null,
        maxNodes: Int = 320,
        reverseTopLevel: Boolean = false,
        maxVisitedNodes: Int = 750,
        visitedCounter: IntArray = intArrayOf(0),
        filterInvisible: Boolean = false,
        is99MapStrategy: Boolean = false,
        mapContainersSeen: MutableList<String>? = null,
        truncatedFlag: BooleanArray? = null
    ) {
        if (node == null) return
        val maxDepth = if (is99MapStrategy) 56 else 48
        if (depth > maxDepth || out.size >= maxNodes || visitedCounter[0] >= maxVisitedNodes) {
            truncatedFlag?.set(0, true)
            return
        }
        if (isSystemBarNode(node)) return
        if (filterInvisible && depth > 0) {
            val visible = try { node.isVisibleToUser } catch (_: Throwable) { true }
            if (!visible) return
        }
        visitedCounter[0]++

        val rawTextSeq = try { node.text } catch (_: Throwable) { null }
        val rawDescSeq = try { node.contentDescription } catch (_: Throwable) { null }
        val rawText = rawTextSeq?.toString()?.let { normalizeSpaces(it) }.orEmpty()
        val rawDesc = rawDescSeq?.toString()?.let { normalizeSpaces(it) }.orEmpty()
        val count = try { node.childCount } catch (_: Exception) { 0 }

        val suppressNode = isTopEarningsOrNonOfferNode(node, rawText, rawDesc, windowBounds)
        if (suppressNode) {
            val combinedLower = "$rawText $rawDesc".lowercase()
            if (is99MapStrategy && (combinedLower.contains("r$") || EARNINGS_AMOUNT_ONLY_REGEX.matches(rawText))) {
                ClickCertoDiagLog.logThrottled(
                    key = "99_suppressed_fare_node",
                    tag = "99_PARSER",
                    message = "Nó R$ suprimido (isTopEarningsOrNonOfferNode): '${rawText.ifEmpty { rawDesc }.take(28)}' @ ${describeNodeForDiag(node, count)}",
                    minIntervalMs = 3_500L
                )
            }
            val isWholePromoSubtree = count <= 2 ||
                combinedLower.contains("valor recebido") ||
                combinedLower.contains("99 abastece") ||
                combinedLower.contains("99abastece") ||
                combinedLower.contains("posto de serviço") ||
                combinedLower.contains("posto de servico")
            if (isWholePromoSubtree) return
        }

        val seenOnNode = HashSet<String>(4)
        if (!suppressNode) {
            if (rawText.isNotEmpty()) appendNormalizedLines(rawText, seenOnNode, out)
            if (rawDesc.isNotEmpty()) appendNormalizedLines(rawDesc, seenOnNode, out)
        }

        if (rawText.isEmpty() && rawDesc.isEmpty()) {
            if (depth <= 6 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    appendNormalizedLines(node.paneTitle, seenOnNode, out)
                } catch (_: Throwable) {
                }
            }
            if (count == 0) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        appendNormalizedLines(node.stateDescription, seenOnNode, out)
                    } catch (_: Throwable) {
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        appendNormalizedLines(node.hintText, seenOnNode, out)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        if (count <= 0) return

        // Impede que MapView (Google/DiDi) consuma todo o orçamento com marcadores POI do mapa.
        // Para a 99, percorre de trás para frente (cartão/bottom sheet costuma ficar no topo do Z-order)
        // com orçamento próprio maior e profundidade controlada. Uber e InDrive mantêm o comportamento original.
        if (isLikelyMapSubtree(node, count)) {
            if (is99MapStrategy) {
                if (mapContainersSeen != null && mapContainersSeen.size < 8) {
                    mapContainersSeen.add(describeNodeForDiag(node, count))
                }
                val mapBudgetLimit = minOf(maxVisitedNodes, visitedCounter[0] + 180)
                for (i in count - 1 downTo 0) {
                    if (out.size >= maxNodes || visitedCounter[0] >= mapBudgetLimit) {
                        truncatedFlag?.set(0, true)
                        break
                    }
                    val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                    collectNodes(
                        node = child,
                        out = out,
                        depth = depth + 1,
                        windowBounds = windowBounds,
                        maxNodes = maxNodes,
                        reverseTopLevel = false,
                        maxVisitedNodes = mapBudgetLimit,
                        visitedCounter = visitedCounter,
                        filterInvisible = filterInvisible,
                        is99MapStrategy = true,
                        mapContainersSeen = mapContainersSeen,
                        truncatedFlag = truncatedFlag
                    )
                }
            } else {
                val mapBudgetLimit = minOf(maxVisitedNodes, visitedCounter[0] + 45)
                for (i in 0 until count) {
                    if (out.size >= maxNodes || visitedCounter[0] >= mapBudgetLimit) {
                        truncatedFlag?.set(0, true)
                        break
                    }
                    val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                    collectNodes(child, out, depth + 1, windowBounds, maxNodes, false, mapBudgetLimit, visitedCounter, filterInvisible)
                }
            }
            return
        }

        // Quando reverseTopLevel=true, atravessa wrappers estruturais (DecorView/LinearLayout/FrameLayout/CoordinatorLayout)
        // sem inverter listas (RecyclerView/ListView/ScrollView), containers de mapa nem nós com filhos diretos de texto.
        val shouldReverseChildren = reverseTopLevel &&
            depth < 9 &&
            count in 2..16 &&
            isOverlayLayerContainer(node) &&
            !hasDirectTextChildren(node, count)
        if (shouldReverseChildren) {
            for (i in count - 1 downTo 0) {
                if (out.size >= maxNodes || visitedCounter[0] >= maxVisitedNodes) {
                    truncatedFlag?.set(0, true)
                    break
                }
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                val childCount = try { child.childCount } catch (_: Exception) { 0 }
                val childCanReverse = depth < 7 && isOverlayLayerContainer(child) && !hasDirectTextChildren(child, childCount)
                collectNodes(
                    node = child,
                    out = out,
                    depth = depth + 1,
                    windowBounds = windowBounds,
                    maxNodes = maxNodes,
                    reverseTopLevel = childCanReverse,
                    maxVisitedNodes = maxVisitedNodes,
                    visitedCounter = visitedCounter,
                    filterInvisible = filterInvisible,
                    is99MapStrategy = is99MapStrategy,
                    mapContainersSeen = mapContainersSeen,
                    truncatedFlag = truncatedFlag
                )
            }
        } else {
            val propagateReverse = reverseTopLevel && depth < 9 && !isScrollableListContainer(node) && (count == 1 || !isOverlayLayerContainer(node))
            for (i in 0 until count) {
                if (out.size >= maxNodes || visitedCounter[0] >= maxVisitedNodes) {
                    truncatedFlag?.set(0, true)
                    break
                }
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                collectNodes(
                    node = child,
                    out = out,
                    depth = depth + 1,
                    windowBounds = windowBounds,
                    maxNodes = maxNodes,
                    reverseTopLevel = propagateReverse,
                    maxVisitedNodes = maxVisitedNodes,
                    visitedCounter = visitedCounter,
                    filterInvisible = filterInvisible,
                    is99MapStrategy = is99MapStrategy,
                    mapContainersSeen = mapContainersSeen,
                    truncatedFlag = truncatedFlag
                )
            }
        }
    }

    private fun findOfferButtonNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int = 0,
        maxVisitedNodes: Int = 640,
        visitedCounter: IntArray = intArrayOf(0),
        filterInvisible: Boolean = false,
        allowMapSubtreeDescend: Boolean = false,
        maxDepth: Int = 46,
        mapDescendBudget: Int = 220,
        mapContainersSeen: MutableList<String>? = null
    ) {
        if (node == null || depth > maxDepth || out.size >= 8 || visitedCounter[0] >= maxVisitedNodes) return
        if (isSystemBarNode(node)) return
        if (filterInvisible && depth > 0) {
            val visible = try { node.isVisibleToUser } catch (_: Throwable) { true }
            if (!visible) return
        }
        visitedCounter[0]++
        val txt = try { node.text?.toString()?.let { normalizeSpaces(it) } } catch (_: Throwable) { null }
        val desc = try { node.contentDescription?.toString()?.let { normalizeSpaces(it) } } catch (_: Throwable) { null }
        if (isOfferButtonText(txt) || isOfferButtonText(desc)) {
            out.add(node)
        }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        if (count <= 0) return

        val isMapContainer = isLikelyMapSubtree(node, count)
        if (isMapContainer) {
            if (!allowMapSubtreeDescend) {
                // Preserva integralmente o comportamento atual de Uber e InDrive
                return
            }
            if (mapContainersSeen != null && mapContainersSeen.size < 8) {
                mapContainersSeen.add(describeNodeForDiag(node, count))
            }
            // Na 99, o cartão e o botão da oferta podem estar aninhados dentro do contêiner de mapa:
            // explora os descendentes de trás para frente respeitando limite de nós e profundidade.
            val localMapBudget = minOf(maxVisitedNodes, visitedCounter[0] + mapDescendBudget)
            val localMaxDepth = minOf(maxDepth, depth + 12)
            for (i in count - 1 downTo 0) {
                if (out.size >= 8 || visitedCounter[0] >= localMapBudget) break
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                findOfferButtonNodes(
                    node = child,
                    out = out,
                    depth = depth + 1,
                    maxVisitedNodes = localMapBudget,
                    visitedCounter = visitedCounter,
                    filterInvisible = filterInvisible,
                    allowMapSubtreeDescend = true,
                    maxDepth = localMaxDepth,
                    mapDescendBudget = maxOf(60, mapDescendBudget / 2),
                    mapContainersSeen = mapContainersSeen
                )
            }
            return
        }

        // Percorre de trás para frente: bottom sheets / Radar / cards flutuantes ficam no fim da árvore (acima do mapa)
        for (i in count - 1 downTo 0) {
            if (out.size >= 8 || visitedCounter[0] >= maxVisitedNodes) break
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            findOfferButtonNodes(
                node = child,
                out = out,
                depth = depth + 1,
                maxVisitedNodes = maxVisitedNodes,
                visitedCounter = visitedCounter,
                filterInvisible = filterInvisible,
                allowMapSubtreeDescend = allowMapSubtreeDescend,
                maxDepth = maxDepth,
                mapDescendBudget = mapDescendBudget,
                mapContainersSeen = mapContainersSeen
            )
        }
    }

    private val NINE_NINE_SPLIT_CAT_REGEX = Regex(
        "\\b(?:pop|plus|comfort|conforto|turbo|poupa|expresso|negocia|entrega|t[aá]xi|mulher|moto)\\b",
        RegexOption.IGNORE_CASE
    )
    private val NINE_NINE_SPLIT_PAY_REGEX = Regex(
        "\\b(?:dinheiro|cart[ãa]o|pix|pgto|pagamento|voucher|empresa|exclusiv[oa]|taxa\\s+din[âa]mica)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun is99OfferText(joinedLower: String): Boolean {
        if (joinedLower.contains("negocia") ||
            joinedLower.contains("não afeta a ta") ||
            joinedLower.contains("nao afeta a ta") ||
            joinedLower.contains("aceitar por r$") ||
            joinedLower.contains("aceitar por") ||
            joinedLower.contains("solicitações") ||
            joinedLower.contains("solicitacoes") ||
            joinedLower.contains("escolha uma") ||
            joinedLower.contains("isso é tudo por enquanto") ||
            joinedLower.contains("isso e tudo por enquanto") ||
            joinedLower.contains("tarifa base") ||
            joinedLower.contains("taxa de parada") ||
            joinedLower.contains("parada(s)") ||
            joinedLower.contains("taxa dinâmica") ||
            joinedLower.contains("taxa dinamica") ||
            joinedLower.contains("multiplicador") ||
            joinedLower.contains("turbinada") ||
            joinedLower.contains("corrida garantida") ||
            joinedLower.contains("ganho garantido") ||
            joinedLower.contains("cpf e cartão verif") ||
            joinedLower.contains("cpf e cartao verif") ||
            joinedLower.contains("cartão verif") ||
            joinedLower.contains("cartao verif") ||
            joinedLower.contains("perfil premium") ||
            joinedLower.contains("pgto. no app") ||
            joinedLower.contains("pgto no app") ||
            joinedLower.contains("pagamento no app") ||
            joinedLower.contains("99pop") ||
            joinedLower.contains("99plus") ||
            joinedLower.contains("99moto") ||
            joinedLower.contains("99entrega") ||
            joinedLower.contains("99taxi") ||
            joinedLower.contains("99táxi") ||
            joinedLower.contains("99mulher") ||
            joinedLower.contains("99turbo") ||
            joinedLower.contains("99poupa") ||
            joinedLower.contains("99expresso") ||
            joinedLower.contains("electric-pro") ||
            joinedLower.contains("eletric-pro") ||
            joinedLower.contains("eletric pro") ||
            joinedLower.contains("pop express") ||
            joinedLower.contains("pop expresso") ||
            joinedLower.contains("pop turbo")
        ) {
            return true
        }
        if (NINE_NINE_BADGE_REGEX.containsMatchIn(joinedLower)) return true
        if (joinedLower.contains("aceitar corrida") ||
            joinedLower.contains("aceitar viagem") ||
            joinedLower.contains("aceitar pedido") ||
            joinedLower.contains("deslize para aceitar") ||
            joinedLower.contains("deslizar para aceitar") ||
            joinedLower.contains("toque para aceitar") ||
            joinedLower.contains("tocar para aceitar") ||
            joinedLower.contains("arraste para aceitar") ||
            joinedLower.contains("arrastar para aceitar")
        ) {
            return true
        }
        return NINE_NINE_SPLIT_CAT_REGEX.containsMatchIn(joinedLower) ||
            has99CategoryBadge(joinedLower)
    }

    private fun has99CategoryBadge(joinedLower: String): Boolean {
        return NINE_NINE_SPLIT_CAT_REGEX.containsMatchIn(joinedLower) ||
            joinedLower.contains("99pop") ||
            joinedLower.contains("99plus") ||
            joinedLower.contains("99moto") ||
            joinedLower.contains("99entrega") ||
            joinedLower.contains("99turbo") ||
            joinedLower.contains("99poupa") ||
            joinedLower.contains("99táxi") ||
            joinedLower.contains("99taxi") ||
            joinedLower.contains("electric-pro") ||
            joinedLower.contains("eletric-pro")
    }

    private fun hasStrongOfferHint(joinedLower: String, pairsCount: Int, hasAcceptCta: Boolean = false): Boolean {
        if (!hasAcceptCta && IN_TRIP_BLOCK_KEYWORDS.any { joinedLower.contains(it) }) return false
        if (pairsCount >= 2 && (
                joinedLower.contains("est. de") ||
                    joinedLower.contains("radar de viagens") ||
                    joinedLower.contains("tenho interesse") ||
                    joinedLower.contains("pedido de viagem") ||
                    joinedLower.contains("ofereça sua tarifa") ||
                    joinedLower.contains("ofereca sua tarifa") ||
                    joinedLower.contains("aceitar por") ||
                    joinedLower.contains("exclusivo") ||
                    joinedLower.contains("priority") ||
                    joinedLower.contains("prioritário") ||
                    joinedLower.contains("prioritario") ||
                    joinedLower.contains("uberx") ||
                    joinedLower.contains("uber x") ||
                    joinedLower.contains("comfort") ||
                    joinedLower.contains("verificado") ||
                    is99OfferText(joinedLower) ||
                    (joinedLower.contains("corridas") && joinedLower.contains("/km"))
                )
        ) {
            return true
        }
        return false
    }

    private fun sliceTop99ListCard(lines: List<String>): List<String> {
        if (lines.size < 6) return lines
        val pairs = extractTimeDistancePairs(lines)
        if (pairs.size < 2) return lines

        val joined = lines.joinToString(" ").lowercase()
        val hasExplicitListHeader = joined.contains("solicitações") ||
            joined.contains("solicitacoes") ||
            joined.contains("escolha uma") ||
            lines.any { it.trim().equals("escolher", ignoreCase = true) }
        val fares = extractMainFareOccurrences(lines)
        val hasMultipleCardsEvidence = hasExplicitListHeader || (pairs.size >= 3 && fares.size >= 2)
        if (!hasMultipleCardsEvidence) {
            return lines
        }

        val secondPairLine = pairs[1].lineIndex
        val thirdPairLine = pairs.getOrNull(2)?.lineIndex ?: lines.size
        val secondCardFareIdx = fares.firstOrNull { it.lineIndex > secondPairLine }?.lineIndex
        val originalHasOfferBtn = lines.any { isOfferButtonText(it) }

        fun acceptSliceOrOriginal(candidate: List<String>, reason: String): List<String> {
            val keepsFare = fares.isEmpty() || extractMainFareOccurrences(candidate).isNotEmpty()
            val keepsBtn = hasExplicitListHeader || !originalHasOfferBtn || candidate.any { isOfferButtonText(it) }
            if (keepsFare && keepsBtn && candidate.size >= 4) {
                ClickCertoDiagLog.logThrottled(
                    key = "99_slice_applied",
                    tag = "99_PARSER",
                    message = "sliceTop99ListCard cortou ${lines.size}->${candidate.size} linhas ($reason)",
                    minIntervalMs = 3_000L
                )
                return candidate
            }
            ClickCertoDiagLog.logThrottled(
                key = "99_slice_skipped",
                tag = "99_PARSER",
                message = "sliceTop99ListCard preservou ${lines.size} linhas (corte '$reason' perderia R$=${!keepsFare} ou botão=${!keepsBtn})",
                minIntervalMs = 3_000L
            )
            return lines
        }

        // Na tela "< Solicitações" da 99, lê SEMPRE apenas o 1º card do topo (até o 1º botão "Escolher").
        // Se Card 1 tiver parada intermediária (3+ pares antes de "Escolher"), avança até antes do R$ do Card 2.
        val searchEndForBtn = minOf(lines.size, secondCardFareIdx ?: lines.size)
        val firstEscolherIdx = (secondPairLine + 1 until searchEndForBtn).firstOrNull { idx ->
            val trimmed = lines[idx].trim().lowercase()
            trimmed == "escolher" || OFFER_BUTTON_REGEX.matches(trimmed)
        }
        if (firstEscolherIdx != null) {
            return acceptSliceOrOriginal(lines.subList(0, firstEscolherIdx + 1), "botão_1o_card@$firstEscolherIdx")
        }

        if (secondCardFareIdx != null && secondCardFareIdx > secondPairLine + 1) {
            val cutIdx = (secondCardFareIdx - 1).coerceIn(secondPairLine + 1, lines.size)
            return acceptSliceOrOriginal(lines.subList(0, cutIdx), "antes_2o_valor@$cutIdx")
        }

        // Só corta no 3º par se houver cabeçalho explícito de lista OU um 2º valor R$ real entre o 2º e 3º par
        // (protege corridas únicas com parada intermediária).
        if (pairs.size >= 3 && thirdPairLine > secondPairLine + 1) {
            val nextCardFareIdx = fares.firstOrNull { it.lineIndex > secondPairLine && it.lineIndex < thirdPairLine }?.lineIndex
            if (nextCardFareIdx != null || hasExplicitListHeader) {
                val cutIdx = if (nextCardFareIdx != null) {
                    (nextCardFareIdx - 1).coerceIn(secondPairLine + 1, thirdPairLine)
                } else {
                    thirdPairLine
                }
                if (cutIdx in (secondPairLine + 1)..lines.size) {
                    return acceptSliceOrOriginal(lines.subList(0, cutIdx), "3o_par@$cutIdx")
                }
            }
        }
        return lines
    }

    private fun isolate99NegociaCardLines(lines: List<String>): List<String> {
        if (lines.size < 6) return lines
        val joined = lines.joinToString(" ").lowercase()
        val isNegocia = joined.contains("negocia") || joined.contains("aceitar por r$")
        if (!isNegocia) return lines

        val origPairs = extractTimeDistancePairs(lines)
        val origFares = extractMainFareOccurrences(lines)
        if (origFares.isEmpty() || origPairs.isEmpty()) return lines

        val negociaIdx = lines.indexOfFirst { it.lowercase().contains("negocia") }
        val firstPairLine = origPairs.first().lineIndex
        val fareBeforePair = origFares.firstOrNull { it.lineIndex <= firstPairLine }?.lineIndex
        val startIdx = when {
            negociaIdx in 0..firstPairLine -> negociaIdx
            fareBeforePair != null -> fareBeforePair
            else -> 0
        }.coerceIn(0, lines.lastIndex)

        val secondPairLine = origPairs.getOrNull(1)?.lineIndex ?: firstPairLine
        val aceitarPorIdx = (secondPairLine + 1 until lines.size).firstOrNull { idx ->
            lines[idx].lowercase().contains("aceitar por")
        }
        val endInclusive = (aceitarPorIdx ?: lines.lastIndex).coerceIn(startIdx, lines.lastIndex)
        if (startIdx == 0 && endInclusive == lines.lastIndex) return lines

        val candidate = lines.subList(startIdx, endInclusive + 1)
        val keepsFare = extractMainFareOccurrences(candidate).isNotEmpty()
        val keepsPairs = extractTimeDistancePairs(candidate).size >= minOf(2, origPairs.size)
        return if (keepsFare && keepsPairs && candidate.size >= 4) candidate else lines
    }

    /**
     * Isola APENAS o cartaz da oferta de corrida (container que possui o botão
     * Aceitar/Corresponder/Selecionar/Recusar/Ofertar/Tenho interesse + valor R$ + pares de tempo/km).
     * Na tela "< Solicitações" da 99, prioriza sempre o 1º cartão do topo da tela.
     * No inDrive, os selos de tempo/km ("3 min"/"1,3 km" e "23 min"/"9,7 km") ficam no mapa acima do cartão,
     * por isso a varredura completa da tela garante ler ambos os trechos.
     */
    fun extractOfferCardLines(
        root: AccessibilityNodeInfo?,
        packageName: String,
        windowBounds: Rect? = null
    ): List<String> {
        if (root == null) return emptyList()
        val resolvedWindowBounds = if (windowBounds != null && windowBounds.width() > 100 && windowBounds.height() > 100) {
            windowBounds
        } else {
            Rect().also { r ->
                try {
                    root.getBoundsInScreen(r)
                } catch (_: Throwable) {
                }
            }.takeIf { it.width() > 100 && it.height() > 100 }
        }
        val isUber = DriverSettings.isUberPackage(packageName)
        val is99 = DriverSettings.is99Package(packageName)
        val isInDrive = DriverSettings.isInDrivePackage(packageName)
        val isMonitoredOfferApp = isUber || is99 || isInDrive
        val appDiagLabel = DriverSettings.appNameFromPackage(packageName)
        val minPreferredPairs = 2

        fun evaluateWindowLines(lines: List<String>, allowSinglePair: Boolean): List<String>? {
            if (lines.isEmpty()) return null
            val joined = lines.joinToString(" ").lowercase()
            val hasOfferBtnInAll = lines.any { isOfferButtonText(it) }
            val hasAcceptOrPickCta = lines.any { isAcceptOrPickButtonText(it) }
            val prelimPairs = extractTimeDistancePairs(lines)
            // Cards da 99 com contador na borda ("Perfil Premium", "Taxa de parada", "R$/km", 2 trechos) nem sempre exibem texto "Aceitar"
            val hasStrongOfferProof = hasAcceptOrPickCta ||
                (prelimPairs.size >= 2 && (joined.contains("/km") || (is99 && is99OfferText(joined))))
            val isInTripBlocked = IN_TRIP_BLOCK_KEYWORDS.any { joined.contains(it) } && !hasStrongOfferProof
            if (isInTripBlocked) return null
            val isEarningsScreenBlocked = DAILY_EARNINGS_SCREEN_BLOCK_KEYWORDS.any { joined.contains(it) } && !hasStrongOfferProof
            if (isEarningsScreenBlocked) return null
            val hasEarningsPillOnly = lines.any { EARNINGS_PILL_ARROW_REGEX.matches(it) } &&
                !hasOfferBtnInAll && !hasAcceptOrPickCta && !joined.contains("/km")
            if (hasEarningsPillOnly) return null
            val hasRealOfferStructure = hasAcceptOrPickCta ||
                prelimPairs.size >= 2 ||
                (prelimPairs.isNotEmpty() && lines.any { looksLikeStreetAddress(cleanAddressText(it)) })
            if (IDLE_SCREEN_MARKERS.any { joined.contains(it) } && !hasRealOfferStructure) {
                return null
            }

            val hasInDriveModalAction = joined.contains("fechar") || joined.contains("pular")
            val hasInDriveOffer = isInDrive && (
                hasOfferBtnInAll ||
                    joined.contains("pedido de viagem") ||
                    joined.contains("ofereça sua tarifa") ||
                    joined.contains("ofereca sua tarifa") ||
                    joined.contains("aceitar por") ||
                    ((joined.contains("preço justo") || joined.contains("preco justo")) && hasInDriveModalAction)
                )
            val is99List = is99 &&
                (joined.contains("escolha uma") || ((joined.contains("solicitações") || joined.contains("solicitacoes")) && (prelimPairs.isNotEmpty() || hasAcceptOrPickCta)))
            val has99RateOrBadge = is99 && (
                is99OfferText(joined) ||
                    has99CategoryBadge(joined) ||
                    hasOfferBtnInAll ||
                    hasAcceptOrPickCta ||
                    joined.contains("prioritário") ||
                    joined.contains("prioritario") ||
                    (joined.contains("corridas") && joined.contains("/km")) ||
                    joined.contains("/km")
                )
            val hasUberRateOrBadge = isUber && (
                joined.contains("est. de") ||
                    joined.contains("/km") ||
                    joined.contains("exclusivo") ||
                    joined.contains("priority") ||
                    joined.contains("prioritário") ||
                    joined.contains("prioritario") ||
                    joined.contains("uberx") ||
                    joined.contains("uber x") ||
                    joined.contains("comfort") ||
                    joined.contains("black") ||
                    joined.contains("green") ||
                    joined.contains("uber moto") ||
                    joined.contains("uber flash") ||
                    joined.contains("flash") ||
                    joined.contains("uber pet") ||
                    joined.contains("uber bag") ||
                    joined.contains("uber taxi") ||
                    joined.contains("uber táxi") ||
                    joined.contains("uber teens") ||
                    joined.contains("uber elétrico") ||
                    joined.contains("uber eletrico") ||
                    joined.contains("viagem longa") ||
                    joined.contains("incluído") ||
                    joined.contains("incluido") ||
                    joined.contains("dinâmica incluída") ||
                    joined.contains("dinamica incluida") ||
                    joined.contains("preço dinâmico") ||
                    joined.contains("preco dinamico") ||
                    joined.contains("tenho interesse") ||
                    joined.contains("corresponder")
                )

            val fares = extractMainFareOccurrences(lines)
            if (fares.isEmpty()) return null
            val pairs = extractTimeDistancePairs(lines)
            val hasRatePerKm = joined.contains("/km")
            val hasIdleUiText = !hasAcceptOrPickCta && !is99List && !has99RateOrBadge && IDLE_SCREEN_MARKERS.any { joined.contains(it) }
            val hasDistAndTimeInLines = is99 &&
                DIST_WORD_REGEX.containsMatchIn(joined) &&
                TIME_WORD_REGEX.containsMatchIn(joined)
            val has99PopupStruct = is99 && (
                (pairs.size >= 2 && (
                    has99CategoryBadge(joined) ||
                        extractRating(lines) != "—" ||
                        joined.contains("novo") ||
                        lines.any { looksLikeStreetAddress(cleanAddressText(it)) }
                )) ||
                (hasDistAndTimeInLines && (
                    extractRating(lines) != "—" ||
                        lines.any { looksLikeStreetAddress(cleanAddressText(it)) }
                )) ||
                (has99RateOrBadge && (pairs.isNotEmpty() || hasRatePerKm))
            )

            if (isInDrive) {
                val hasInDriveModalPair = hasRatePerKm && joined.contains("~") && hasInDriveModalAction
                if ((hasInDriveOffer || hasInDriveModalPair) && (pairs.size >= 2 || (allowSinglePair && (pairs.isNotEmpty() || hasRatePerKm)))) {
                    return lines
                }
                return null
            }

            val hasHint = hasOfferBtnInAll ||
                is99List ||
                hasStrongOfferHint(joined, pairs.size, hasAcceptOrPickCta) ||
                hasUberRateOrBadge ||
                has99RateOrBadge ||
                has99PopupStruct
            if (!hasHint) return null
            if (pairs.size >= 2) {
                return if (is99) sliceTop99ListCard(lines) else lines
            }
            if (allowSinglePair) {
                val hasDistAndTimeTokens = is99 &&
                    DIST_WORD_REGEX.containsMatchIn(joined) &&
                    TIME_WORD_REGEX.containsMatchIn(joined)
                if (pairs.isNotEmpty() ||
                    hasDistAndTimeTokens ||
                    (isInDrive && hasInDriveOffer && hasRatePerKm) ||
                    (hasAcceptOrPickCta && hasRatePerKm)
                ) {
                    return if (is99) sliceTop99ListCard(lines) else lines
                }
            }
            return null
        }

        // 1) CAMINHO ULTRA-RÁPIDO (1 passagem no topo/Z-order da janela, com cap controlado no MapView):
        // Para Uber, 99 e InDrive, nunca descarta nós por isVisibleToUser pois bottom sheets e modais
        // sobre o mapa podem conter nós intermediários que retornam isVisibleToUser=false na acessibilidade.
        val filterInvisibleNodes = if (isMonitoredOfferApp) false else (try { root.isVisibleToUser } catch (_: Throwable) { false })
        val fastMaxNodes = if (isMonitoredOfferApp) 380 else 260
        val fastMaxVisited = if (isMonitoredOfferApp) 760 else 480
        val fastLines = ArrayList<String>(if (isMonitoredOfferApp) 192 else 128)
        val fastVisited = intArrayOf(0)
        val fastTruncated = booleanArrayOf(false)
        val mapContainersSeen = if (isMonitoredOfferApp) mutableListOf<String>() else null
        collectNodes(
            node = root,
            out = fastLines,
            windowBounds = resolvedWindowBounds,
            maxNodes = fastMaxNodes,
            reverseTopLevel = true,
            maxVisitedNodes = fastMaxVisited,
            visitedCounter = fastVisited,
            filterInvisible = filterInvisibleNodes,
            is99MapStrategy = isMonitoredOfferApp,
            mapContainersSeen = mapContainersSeen,
            truncatedFlag = fastTruncated
        )
        val fastComplete = if (isMonitoredOfferApp) {
            !fastTruncated[0] && fastVisited[0] < fastMaxVisited && fastLines.size < (fastMaxNodes - 10)
        } else {
            fastVisited[0] < fastMaxVisited && fastLines.size < (fastMaxNodes - 10)
        }
        evaluateWindowLines(fastLines, allowSinglePair = isInDrive || is99 || isUber || fastComplete)?.let {
            if (isMonitoredOfferApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_extract_fast_ok",
                    tag = "${appDiagLabel}_PARSER",
                    message = "FastPass $appDiagLabel: ${it.size} linhas, nós=${fastVisited[0]}/$fastMaxVisited, trunc=${fastTruncated[0]}, mapas=${mapContainersSeen?.size ?: 0} [${mapContainersSeen?.joinToString(",").orEmpty()}] txt=${compactTextsPreview(it)}",
                    minIntervalMs = 2_500L
                )
            }
            return it
        }

        // Só encerra cedo quando toda a janela foi percorrida sem truncamento (incluindo mapas) e não havia R$ nem botão
        if (fastComplete &&
            !fastLines.any { it.contains("R$", ignoreCase = true) || isOfferButtonText(it) }
        ) {
            if (isMonitoredOfferApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_extract_fast_empty",
                    tag = "${appDiagLabel}_PARSER",
                    message = "$appDiagLabel descartada (sem R$ nem botão, trunc=false): nós=${fastVisited[0]}/$fastMaxVisited, txt=${fastLines.size}, mapas=${mapContainersSeen?.size ?: 0} [${mapContainersSeen?.joinToString(",").orEmpty()}] amostra=${compactTextsPreview(fastLines)}",
                    minIntervalMs = 3_500L
                )
            }
            return emptyList()
        }

        // 2) Busca focada a partir do botão Aceitar/Escolher/Tenho interesse (quando há lista Radar ou árvore profunda)
        val buttonNodes = mutableListOf<AccessibilityNodeInfo>()
        val btnVisited = intArrayOf(0)
        val btnMaxVisited = if (isMonitoredOfferApp) 1280 else 640
        findOfferButtonNodes(
            node = root,
            out = buttonNodes,
            maxVisitedNodes = btnMaxVisited,
            visitedCounter = btnVisited,
            filterInvisible = filterInvisibleNodes,
            allowMapSubtreeDescend = isMonitoredOfferApp,
            maxDepth = if (isMonitoredOfferApp) 56 else 46,
            mapDescendBudget = 220,
            mapContainersSeen = mapContainersSeen
        )
        if (isMonitoredOfferApp) {
            val btnLabels = buttonNodes.take(4).mapNotNull { n ->
                val t = try { n.text?.toString()?.trim() } catch (_: Throwable) { null }
                val d = try { n.contentDescription?.toString()?.trim() } catch (_: Throwable) { null }
                (t?.takeIf { it.isNotEmpty() } ?: d?.takeIf { it.isNotEmpty() })?.take(22)
            }
            ClickCertoDiagLog.logThrottled(
                key = "${appDiagLabel}_btn_scan",
                tag = "${appDiagLabel}_PARSER",
                message = "Busca botões $appDiagLabel: encontrados=${buttonNodes.size} [${btnLabels.joinToString(",")}], nós=${btnVisited[0]}/$btnMaxVisited, mapas=${mapContainersSeen?.size ?: 0} [${mapContainersSeen?.distinct()?.joinToString(",").orEmpty()}]",
                minIntervalMs = 2_500L
            )
        }
        if (is99 && buttonNodes.size > 1) {
            buttonNodes.sortBy { node ->
                val r = Rect()
                try {
                    node.getBoundsInScreen(r)
                } catch (_: Exception) {
                }
                if (r.height() > 0 && r.bottom > 0) r.top else Int.MAX_VALUE
            }
        }

        var singlePairFallback: List<String>? = null
        for (btn in buttonNodes) {
            var current: AccessibilityNodeInfo? = btn
            var levels = 0
            var lastScannedBounds: Rect? = null
            var lastScannedChildren = -1
            while (current != null && levels < 18) {
                val curChildren = try { current.childCount } catch (_: Exception) { 0 }
                val isSingleChildWrapper = levels > 0 && curChildren == 1
                if (!isSingleChildWrapper) {
                    val curRect = Rect()
                    try {
                        current.getBoundsInScreen(curRect)
                    } catch (_: Exception) {
                    }
                    val tooSmallForCard = curRect.height() in 1..140
                    val sameWrapperAsPrev = lastScannedBounds != null &&
                        curRect.height() > 0 &&
                        curRect == lastScannedBounds &&
                        curChildren == lastScannedChildren
                    if (!tooSmallForCard && !sameWrapperAsPrev) {
                        if (curRect.height() > 0) {
                            lastScannedBounds = Rect(curRect)
                            lastScannedChildren = curChildren
                        }
                        val candidateLines = ArrayList<String>(64)
                        collectNodes(
                            node = current,
                            out = candidateLines,
                            windowBounds = resolvedWindowBounds,
                            maxNodes = 240,
                            reverseTopLevel = false,
                            maxVisitedNodes = 360,
                            filterInvisible = filterInvisibleNodes,
                            is99MapStrategy = isMonitoredOfferApp,
                            mapContainersSeen = mapContainersSeen
                        )
                        if (candidateLines.size >= 4) {
                            val fares = extractMainFareOccurrences(candidateLines)
                            val pairs = extractTimeDistancePairs(candidateLines)
                            val hasRateInCard = isMonitoredOfferApp && candidateLines.any { it.contains("/km", ignoreCase = true) }
                            if (fares.isNotEmpty() && pairs.size >= minPreferredPairs) {
                                val res = if (is99) sliceTop99ListCard(candidateLines) else candidateLines
                                if (isMonitoredOfferApp) {
                                    ClickCertoDiagLog.logThrottled(
                                        key = "${appDiagLabel}_extract_btn_ok",
                                        tag = "${appDiagLabel}_PARSER",
                                        message = "Card $appDiagLabel via botão: ${res.size} linhas, pares=${pairs.size}, fares=${fares.size}, txt=${compactTextsPreview(res)}",
                                        minIntervalMs = 2_500L
                                    )
                                }
                                return res
                            }
                            if (singlePairFallback == null && fares.isNotEmpty() && (pairs.isNotEmpty() || hasRateInCard)) {
                                singlePairFallback = candidateLines
                            }
                        }
                        if (candidateLines.size >= 240) break
                    }
                }
                current = try { current.parent } catch (_: Exception) { null }
                levels++
            }
        }

        // 3) Varredura profunda se a passagem rápida truncou (inclusive dentro de mapa) ou havia botão sem pares completos
        var deepVisitedCount = 0
        val deepTruncated = booleanArrayOf(false)
        if (!fastComplete || buttonNodes.isNotEmpty()) {
            val deepLines = ArrayList<String>(if (isMonitoredOfferApp) 240 else 160)
            val deepVisited = intArrayOf(0)
            val deepMaxVisited = if (isMonitoredOfferApp) 1600 else 900
            collectNodes(
                node = root,
                out = deepLines,
                windowBounds = resolvedWindowBounds,
                maxNodes = if (isMonitoredOfferApp) 620 else 420,
                reverseTopLevel = true,
                maxVisitedNodes = deepMaxVisited,
                visitedCounter = deepVisited,
                filterInvisible = filterInvisibleNodes,
                is99MapStrategy = isMonitoredOfferApp,
                mapContainersSeen = mapContainersSeen,
                truncatedFlag = deepTruncated
            )
            deepVisitedCount = deepVisited[0]
            evaluateWindowLines(deepLines, allowSinglePair = true)?.let {
                if (isMonitoredOfferApp) {
                    ClickCertoDiagLog.logThrottled(
                        key = "${appDiagLabel}_extract_deep_ok",
                        tag = "${appDiagLabel}_PARSER",
                        message = "DeepPass $appDiagLabel: ${it.size} linhas, nós=${deepVisited[0]}/$deepMaxVisited, trunc=${deepTruncated[0]}, mapas=${mapContainersSeen?.size ?: 0} txt=${compactTextsPreview(it)}",
                        minIntervalMs = 2_500L
                    )
                }
                return it
            }
        } else {
            evaluateWindowLines(fastLines, allowSinglePair = true)?.let {
                if (isMonitoredOfferApp) {
                    ClickCertoDiagLog.logThrottled(
                        key = "${appDiagLabel}_extract_fast_single_ok",
                        tag = "${appDiagLabel}_PARSER",
                        message = "FastPass(1par) $appDiagLabel: ${it.size} linhas, nós=${fastVisited[0]}/$fastMaxVisited, txt=${compactTextsPreview(it)}",
                        minIntervalMs = 2_500L
                    )
                }
                return it
            }
        }

        if (singlePairFallback != null) {
            val res = if (is99) sliceTop99ListCard(singlePairFallback) else singlePairFallback
            if (isMonitoredOfferApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_extract_single_fb",
                    tag = "${appDiagLabel}_PARSER",
                    message = "Card $appDiagLabel via fallback: ${res.size} linhas, txt=${compactTextsPreview(res)}",
                    minIntervalMs = 2_500L
                )
            }
            return res
        }

        if (isMonitoredOfferApp) {
            ClickCertoDiagLog.logThrottled(
                key = "${appDiagLabel}_extract_none",
                tag = "${appDiagLabel}_PARSER",
                message = "$appDiagLabel descartada em extractOfferCardLines: fast=${fastVisited[0]}/$fastMaxVisited(trunc=${fastTruncated[0]}), btn=${buttonNodes.size}(${btnVisited[0]}/$btnMaxVisited), deep=$deepVisitedCount(trunc=${deepTruncated[0]}), mapas=${mapContainersSeen?.distinct()?.joinToString(",").orEmpty()} amostra=${compactTextsPreview(fastLines)}",
                minIntervalMs = 3_000L
            )
        }
        return emptyList()
    }

    private fun parseDurationFromGroups(hoursStr: String, minsAfterHourStr: String, onlyMinsStr: String): Int? {
        val onlyMins = onlyMinsStr.toIntOrNull()
        if (onlyMins != null) return onlyMins
        val hours = hoursStr.toIntOrNull() ?: return null
        val mins = minsAfterHourStr.toIntOrNull() ?: 0
        return hours * 60 + mins
    }

    private fun parseDistanceKm(raw: String, unit: String): Double? {
        val num = raw.replace(",", ".").toDoubleOrNull() ?: return null
        return if (unit.equals("m", ignoreCase = true)) num / 1000.0 else num
    }

    private fun cleanAddressText(raw: String): String {
        return raw
            .replace(PREFIX_PAIR_CLEAN_REGEX, "")
            .replace(LEADING_BULLET_REGEX, "")
            .replace(TRAILING_COUNTRY_REGEX, "")
            .replace(TRAILING_PUNCT_REGEX, "")
            .replace(Regex("\\s+,"), ",")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    private fun isNoiseLine(line: String): Boolean {
        val lower = line.lowercase().trim()
        val lowerNoTilde = lower.removePrefix("~").trim()
        if (lower.isEmpty()) return true
        if (lower in ADDRESS_EXACT_NOISE) return true
        if (CLOCK_REGEX.matches(lower) || DATE_ONLY_REGEX.matches(lower)) return true
        if (PURE_DIST_REGEX.matches(lowerNoTilde) || PURE_DURATION_DOT_REGEX.matches(lowerNoTilde)) return true
        if (RATING_ONLY_REGEX.matches(lower) || PARADA_ONLY_REGEX.matches(lower)) return true
        return NOISE_CONTAINS.any { lower.contains(it) }
    }

    private fun isAddressNoiseLine(line: String): Boolean {
        val cleaned = cleanAddressText(line)
        val lower = cleaned.lowercase()
        val lowerNoTilde = lower.removePrefix("~").trim()
        if (lower.length < 3) return true
        if (lower in ADDRESS_EXACT_NOISE) return true
        if (lower.contains("r$") || lower.contains("/km") || lower.contains("/hr") || lower.contains("/h") || lower.contains("/min")) {
            return true
        }
        if (lower.startsWith("hoje,") || lower.startsWith("amanhã,") || lower.startsWith("amanha,") || lower.startsWith("ontem,")) {
            return true
        }
        if (CLOCK_REGEX.matches(lower) || DATE_ONLY_REGEX.matches(lower)) return true
        if (PURE_DIST_REGEX.matches(lowerNoTilde) || PURE_DURATION_DOT_REGEX.matches(lowerNoTilde)) return true
        if (RATING_ONLY_REGEX.matches(lower) || PARADA_ONLY_REGEX.matches(lower)) return true
        if (NOISE_CONTAINS.any { lower.contains(it) }) return true
        if (ADDRESS_UI_PHRASE_CONTAINS.any { lower.contains(it) }) return true
        // Ignora selos genéricos de categoria + pagamento da 99 (ex: "Pop · Dinheiro", "Moto · Pix", "Entrega · Pgto. no app")
        if (NINE_NINE_BADGE_LINE_REGEX.containsMatchIn(cleaned)) {
            return true
        }
        // Precisa conter letras (evita números/símbolos soltos)
        if (!lower.any { it.isLetter() }) return true
        return false
    }

    private fun isPairLine(line: String): Boolean {
        val lower = line.lowercase()
        if (lower.contains("viagem longa") ||
            lower.contains("mais de 45") ||
            lower.contains("espera média") ||
            lower.contains("espera media") ||
            lower.contains("/km") ||
            lower.contains("/h") ||
            lower.contains("chegue antes")
        ) {
            return false
        }
        return UBER_PAIR_REGEX.containsMatchIn(line) ||
            NINETY_NINE_POPUP_PAIR_REGEX.containsMatchIn(line) ||
            NINETY_NINE_LIST_PAIR_REGEX.containsMatchIn(line) ||
            REVERSE_PAIR_REGEX.containsMatchIn(line)
    }

    private fun isStopActionLine(line: String): Boolean {
        val lower = line.lowercase().trim()
        return STOP_ADDRESS_SCAN_KEYWORDS.any { lower.contains(it) }
    }

    private fun isLocalFareNoise(beforeContext: String, afterContext: String): Boolean {
        val tail = afterContext.lowercase().trimStart()
        if (tail.startsWith("/km") || tail.startsWith("/h") || tail.startsWith("/hr") || tail.startsWith("/min")) {
            return true
        }
        val beforeTrim = beforeContext.trimEnd()
        if (beforeTrim.endsWith("+")) {
            return true
        }
        val beforeWindow = beforeTrim.lowercase().takeLast(24)
        val afterWindow = tail.take(28)
        val beforeStop = listOf(
            "tarifa base", "taxa de parada", "est. de", "para retirada", "adicional",
            "ganhos de hoje", "ganhos do dia", "ganho do dia", "ganhos semanais", "ganhos da semana",
            "ganhos totais", "meus ganhos", "resumo de ganhos", "detalhes dos ganhos",
            "ganhos acumulados", "valor acumulado", "acumulado do dia", "acumulado",
            "total do dia", "faturamento do dia", "total de ganhos",
            "valor recebido", "total recebido", "faturamento", "receita",
            "saldo atual", "saldo disponível", "saldo disponivel", "na carteira", "carteira digital",
            "meta diária", "meta diaria", "meta semanal", "horas online", "tempo online",
            "promoção", "promocao", "missão", "missao", "a mais por",
            "99 abastece", "99abastece", "posto de serviço", "posto de servico",
            "combustível", "combustivel", "hoje, mais tarde", "amanhã, mais tarde", "amanha, mais tarde",
            "bônus", "bonus", "dinâmica", "dinamica", "gorjeta", "pedágio", "pedagio",
            "desconto", "cupom", "reembolso", "incentivo", "valor extra", "ganho extra", "taxa de"
        )
        val afterStop = listOf(
            "para retirada", "incluído para", "incluido para",
            "incluída para", "incluida para", "de dinâmica", "de dinamica",
            "tarifa base", "taxa de parada", "inclusa", "incluso",
            "na tarifa base", "ganhos de hoje", "ganhos do dia", "valor acumulado", "acumulado do dia",
            "saldo atual", "valor recebido", "a mais por", "de gorjeta", "de pedágio", "de pedagio",
            "de bônus", "de bonus", "de desconto", "de incentivo", "de reembolso"
        )
        // Se houver outra ocorrência de "r$" separando no contexto antes/depois, limita ao trecho local
        val localBefore = beforeWindow.substringAfterLast("r$", beforeWindow)
        val localAfter = afterWindow.substringBefore("r$")
        if (beforeStop.any { localBefore.contains(it) }) return true
        if (afterStop.any { localAfter.startsWith(it) || localAfter.contains(" $it") }) return true
        return false
    }

    private fun extractMainFareOccurrences(lines: List<String>): List<FareOccurrence> {
        val candidates = mutableListOf<FareOccurrence>()
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase().trim()
            val prevTrim = if (i > 0) lines[i - 1].trim() else ""
            val nextLower = if (i + 1 < lines.size) lines[i + 1].lowercase().trim() else ""

            if (EARNINGS_PILL_ARROW_REGEX.matches(line)) {
                continue
            }
            val isSplitPrefix = lower == "r$" ||
                lower == "~r$" ||
                lower == "aceitar por r$" ||
                lower == "valor: r$" ||
                (lower.length <= 14 && lower.endsWith("r$"))
            val fareMatches = FARE_REGEX.findAll(line).toList()
            if (fareMatches.isEmpty() && !isSplitPrefix) {
                continue
            }
            if (fareMatches.size <= 1 && FARE_SKIP_LINE_CONTAINS.any { lower.contains(it) }) {
                continue
            }
            val lineStartsWithPlus = line.trimStart().startsWith("+")
            if (prevTrim == "+" || Regex("(?:^|\\s)\\+$").containsMatchIn(prevTrim)) {
                continue
            }
            if (fareMatches.size <= 1 && lineStartsWithPlus) {
                continue
            }
            if (fareMatches.size <= 1 && FARE_NEXT_LINE_SKIP.any {
                    nextLower.startsWith(it) || nextLower.contains("para retirada")
                }
            ) {
                if (!nextLower.contains("r$")) {
                    continue
                }
            }

            // Trata casos onde "R$" / "~R$" e "13,04" (ou "13," + "04" / "13" + ",04") vêm em TextViews separados
            if (isSplitPrefix && i + 1 < lines.size) {
                val nextLine = lines[i + 1].trim()
                val nextLineLower = nextLine.lowercase()
                val afterNumLower = if (i + 2 < lines.size) lines[i + 2].lowercase().trim() else ""
                val nextIsTrap = nextLineLower.contains("/km") ||
                    nextLineLower.contains("/h") ||
                    nextLineLower.contains("/min") ||
                    FARE_NEXT_LINE_SKIP.any {
                        afterNumLower.startsWith(it) || afterNumLower.contains("para retirada")
                    }
                if (!nextIsTrap) {
                    val numMatch = Regex("^(?:~\\s*)?(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?,?)").find(nextLine)
                    if (numMatch != null) {
                        var combinedRaw = numMatch.groupValues[1]
                        if (combinedRaw.endsWith(",") && i + 2 < lines.size) {
                            val digitsCents = Regex("^\\d{2}$").find(lines[i + 2].trim())
                            if (digitsCents != null) {
                                combinedRaw += digitsCents.value
                            } else {
                                combinedRaw = combinedRaw.dropLast(1)
                            }
                        } else if (!combinedRaw.contains(",") && !combinedRaw.contains(".") && i + 2 < lines.size) {
                            val sepTrim = lines[i + 2].trim()
                            val centsMatch = Regex("^,\\d{2}$").find(sepTrim)
                            if (centsMatch != null) {
                                combinedRaw += centsMatch.value
                            } else if (sepTrim == "," && i + 3 < lines.size) {
                                val splitCents = Regex("^\\d{2}$").find(lines[i + 3].trim())
                                if (splitCents != null) {
                                    combinedRaw += ",${splitCents.value}"
                                }
                            }
                        }
                        val value = parseFareValue(combinedRaw)
                        if (value != null && value >= 2.0 && value <= 5000.0) {
                            candidates.add(FareOccurrence(i, value))
                        }
                    }
                }
            }

            // Trata caso "R$ 24" seguido de ",50", OU "R$ 24," seguido de "50", OU "R$ 24" + "," + "50" (tipografia split da 99)
            val nextTrim = if (i + 1 < lines.size) lines[i + 1].trim() else ""
            if (fareMatches.size == 1 && i + 1 < lines.size) {
                val m = fareMatches[0]
                val rawWhole = m.groupValues[1].ifEmpty { m.groupValues[2] }
                if (!rawWhole.contains(",") && !rawWhole.contains(".")) {
                    val combinedSplit = when {
                        Regex("^,\\d{2}$").matches(nextTrim) -> "$rawWhole$nextTrim"
                        line.trimEnd().endsWith(",") && Regex("^\\d{2}$").matches(nextTrim) -> "$rawWhole,$nextTrim"
                        nextTrim == "," && i + 2 < lines.size && Regex("^\\d{2}$").matches(lines[i + 2].trim()) -> "$rawWhole,${lines[i + 2].trim()}"
                        else -> null
                    }
                    if (combinedSplit != null) {
                        val value = parseFareValue(combinedSplit)
                        if (value != null && value >= 2.0 && value <= 5000.0) {
                            candidates.add(FareOccurrence(i, value))
                            continue
                        }
                    }
                }
            }

            fareMatches.forEach { match ->
                val before = line.substring(0, match.range.first)
                val endIdx = match.range.last + 1
                val tail = line.substring(endIdx)
                if (isLocalFareNoise(before, tail)) {
                    return@forEach
                }
                val rawFareNum = match.groupValues[1].ifEmpty { match.groupValues[2] }
                val value = parseFareValue(rawFareNum)
                if (value != null && value >= 2.0 && value <= 5000.0) {
                    candidates.add(FareOccurrence(i, value))
                }
            }
        }
        return candidates
    }

    private fun extractMainFares(lines: List<String>): List<Double> {
        return extractMainFareOccurrences(lines).map { it.value }
    }

    /**
     * Seletor estrito para a 99:
     * - Quando o cartão exibe "R$ X,XX/km" (ex.: "R$37,90 R$2,87/km" ou "R$32,37" acima de "R$3,40/km"),
     *   aceita APENAS o valor imediatamente ancorado ao "R$/km" (e compatível com R$/km × km total quando disponível).
     *   Qualquer outro valor R$ na tela (ganhos, dinâmica, bônus, pedágio, contraproposta, etc.) é descartado.
     * - Sem "R$/km", aceita somente um valor logo acima do 1º par tempo/distância do cartão.
     */
    private fun selectStrict99Fare(
        lines: List<String>,
        fareOccurrences: List<FareOccurrence>,
        structuredPairs: List<PairOccurrence>,
        appDisplayedRatePerKm: Double?
    ): FareOccurrence? {
        if (fareOccurrences.isEmpty()) return null
        val firstPairIdx = structuredPairs.firstOrNull()?.lineIndex ?: lines.size
        val scopedCandidates = fareOccurrences.filter { it.lineIndex < firstPairIdx }
            .ifEmpty { fareOccurrences }

        val rateLineIndices = lines.indices.filter { idx ->
            idx <= firstPairIdx && NINE_NINE_RATE_PER_KM_REGEX.containsMatchIn(lines[idx])
        }

        if (rateLineIndices.isNotEmpty()) {
            val anchored = scopedCandidates.filter { occ ->
                rateLineIndices.any { rateIdx ->
                    when {
                        occ.lineIndex == rateIdx -> true
                        occ.lineIndex in (rateIdx - 3) until rateIdx -> {
                            ((occ.lineIndex + 1) until rateIdx).all { betweenIdx ->
                                val mid = lines[betweenIdx].trim()
                                mid.isEmpty() || SPLIT_CENTS_OR_BULLET_REGEX.matches(mid)
                            }
                        }
                        else -> false
                    }
                }
            }
            if (anchored.isEmpty()) {
                return null
            }
            if (appDisplayedRatePerKm != null && structuredPairs.size >= 2) {
                val twoLegKm = structuredPairs[0].km + structuredPairs[1].km
                val allLegsKm = structuredPairs.sumOf { it.km }
                val mathVerified = anchored.filter { occ ->
                    val exp2 = appDisplayedRatePerKm * twoLegKm
                    val expAll = appDisplayedRatePerKm * allLegsKm
                    val ok2 = twoLegKm > 0.1 && abs(occ.value - exp2) <= maxOf(4.5, exp2 * 0.35)
                    val okAll = allLegsKm > 0.1 && abs(occ.value - expAll) <= maxOf(4.5, expAll * 0.35)
                    ok2 || okAll
                }
                return mathVerified.firstOrNull()
            }
            return anchored.first()
        }

        if (structuredPairs.isNotEmpty()) {
            val nearHeader = fareOccurrences.filter { it.lineIndex in maxOf(0, firstPairIdx - 10) until firstPairIdx }
            return nearHeader.firstOrNull()
        }
        return fareOccurrences.first()
    }

    private val PAIR_NOISE_STRIP_REGEX = Regex(
        "viagem\\s+longa(?:\\s*\\([^)]*\\))?|mais\\s+de\\s+\\d+\\s*min(?:uto)?s?|espera\\s+m[ée]dia[^•·\\n]*|chegue\\s+antes[^•·\\n]*|R\\$\\s*[\\d.,]+\\s*/\\s*(?:km|hr?|min)",
        RegexOption.IGNORE_CASE
    )

    private fun extractTimeDistancePairs(lines: List<String>): List<PairOccurrence> {
        val pairs = mutableListOf<PairOccurrence>()
        for (i in lines.indices) {
            val rawLine = lines[i]
            val lower = rawLine.lowercase()
            if (lower.trim().let {
                    it.startsWith("viagem longa") ||
                        it.startsWith("espera média") ||
                        it.startsWith("espera media") ||
                        it.startsWith("chegue antes")
                }
            ) {
                continue
            }
            val line = PAIR_NOISE_STRIP_REGEX.replace(rawLine, " ")
            if (line.isBlank()) continue
            var matchedForward = false
            val lineForwardMatches = mutableListOf<Triple<IntRange, Pair<Int, Double>, String>>()
            for (regex in listOf(UBER_PAIR_REGEX, NINETY_NINE_POPUP_PAIR_REGEX, NINETY_NINE_LIST_PAIR_REGEX, SPACE_COMMA_PAIR_REGEX)) {
                val matches = regex.findAll(line).toList()
                if (matches.isEmpty()) continue
                for (m in matches) {
                    val mins = parseDurationFromGroups(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    val km = parseDistanceKm(m.groupValues[4], m.groupValues[5])
                    if (mins != null && km != null && km >= 0.0 && (mins > 0 || km > 0.0)) {
                        val overlaps = lineForwardMatches.any { existing ->
                            m.range.first <= existing.first.last && m.range.last >= existing.first.first
                        }
                        if (!overlaps) {
                            val safeMins = mins.coerceAtLeast(1)
                            val afterMatch = line.substring(m.range.last + 1)
                            val remainder = cleanAddressText(afterMatch)
                            lineForwardMatches.add(Triple(m.range, safeMins to km, remainder))
                        }
                    }
                }
            }
            if (lineForwardMatches.isNotEmpty()) {
                matchedForward = true
                lineForwardMatches.sortBy { it.first.first }
                for ((_, durDist, remainder) in lineForwardMatches) {
                    val (safeMins, km) = durDist
                    val last = pairs.lastOrNull()
                    val isSamePairNearby = last != null &&
                        last.mins == safeMins &&
                        abs(last.km - km) < 0.001 &&
                        (i - last.lineIndex) in 0..4
                    if (isSamePairNearby && last != null) {
                        if (last.sameLineRemainder.isBlank() && remainder.isNotBlank()) {
                            pairs[pairs.lastIndex] = last.copy(sameLineRemainder = remainder)
                        }
                    } else {
                        pairs.add(PairOccurrence(i, safeMins, km, remainder))
                    }
                }
            }
            if (!matchedForward) {
                val revMatches = REVERSE_PAIR_REGEX.findAll(line).toList()
                for (m in revMatches) {
                    val km = parseDistanceKm(m.groupValues[1], m.groupValues[2])
                    val mins = parseDurationFromGroups(m.groupValues[3], m.groupValues[4], m.groupValues[5])
                    if (mins != null && km != null && km >= 0.0 && (mins > 0 || km > 0.0)) {
                        val safeMins = mins.coerceAtLeast(1)
                        val afterMatch = line.substring(m.range.last + 1)
                        val remainder = cleanAddressText(afterMatch)
                        val last = pairs.lastOrNull()
                        val isDupOfPrev = last != null &&
                            last.mins == safeMins &&
                            abs(last.km - km) < 0.001 &&
                            i == last.lineIndex
                        if (!isDupOfPrev) {
                            pairs.add(PairOccurrence(i, safeMins, km, remainder))
                        }
                    }
                }
                if (revMatches.isEmpty()) {
                    for (m in COMPACT_M_PAIR_REGEX.findAll(line)) {
                        val mins = m.groupValues[1].toIntOrNull()
                        val km = parseDistanceKm(m.groupValues[2], "km")
                        if (mins != null && km != null && mins > 0 && km >= 0.0) {
                            val remainder = cleanAddressText(line.substring(m.range.last + 1))
                            pairs.add(PairOccurrence(i, mins, km, remainder))
                        }
                    }
                    for (m in REVERSE_COMPACT_M_PAIR_REGEX.findAll(line)) {
                        val km = parseDistanceKm(m.groupValues[1], "km")
                        val mins = m.groupValues[2].toIntOrNull()
                        if (mins != null && km != null && mins > 0 && km >= 0.0) {
                            val remainder = cleanAddressText(line.substring(m.range.last + 1))
                            pairs.add(PairOccurrence(i, mins, km, remainder))
                        }
                    }
                }
            }
        }

        // Suporte nativo aos selos do mapa do inDrive e layouts com tempo e distância em TextViews separados (99/Uber):
        // linha i = "3 min" ou "~4 min", linha i+1 = "1,3 km" ou "~1,2 km"
        if (pairs.size < 2) {
            val usedIndexes = mutableSetOf<Int>()
            val sepSet = setOf("•", "·", "-", "–", "—", "|", "(", ")", "embarque", "viagem", "distância", "distancia", "tempo")
            for (i in lines.indices) {
                if (i in usedIndexes || i + 1 >= lines.size) continue
                val cur = lines[i].trim()
                val curLower = cur.lowercase()
                if (curLower.contains("/km") || curLower.contains("km/h") || curLower.contains("para retirada") || curLower.contains("chegue antes")) continue
                var partnerIdx = i + 1
                var next = lines[partnerIdx].trim()
                if (next.lowercase().trimEnd(':') in sepSet && i + 2 < lines.size && (i + 2) !in usedIndexes) {
                    partnerIdx = i + 2
                    next = lines[partnerIdx].trim()
                }
                if (partnerIdx in usedIndexes) continue
                val nextLower = next.lowercase()
                if (nextLower.contains("/km") || nextLower.contains("km/h") || nextLower.contains("para retirada") || nextLower.contains("chegue antes")) continue
                val curIsPostAge = cur.endsWith(".") && Regex("^\\d+\\s*(?:min|seg|h)\\.$", RegexOption.IGNORE_CASE).matches(cur)
                val nextIsPostAge = next.endsWith(".") && Regex("^\\d+\\s*(?:min|seg|h)\\.$", RegexOption.IGNORE_CASE).matches(next)
                if (curIsPostAge || nextIsPostAge) continue

                val durCur = PURE_DURATION_REGEX.find(cur) ?: RELAXED_DURATION_LINE_REGEX.find(cur)
                val distNext = PURE_DIST_REGEX.find(next) ?: RELAXED_DIST_LINE_REGEX.find(next)
                if (durCur != null && distNext != null) {
                    val mins = parseDurationFromGroups(durCur.groupValues[1], durCur.groupValues[2], durCur.groupValues[3])
                    val parts = Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)", RegexOption.IGNORE_CASE).find(next)
                    val km = if (parts != null) parseDistanceKm(parts.groupValues[1], parts.groupValues[2]) else null
                    if (mins != null && km != null && mins > 0 && km >= 0.0) {
                        val isDup = pairs.any { it.mins == mins && abs(it.km - km) < 0.001 }
                        if (!isDup) {
                            pairs.add(PairOccurrence(i, mins, km, ""))
                        }
                        usedIndexes.add(i)
                        usedIndexes.add(partnerIdx)
                    }
                    continue
                }
                if (durCur != null) {
                    val splitDistMatch = SPLIT_DIST_WITH_ADDR_REGEX.find(next)
                    if (splitDistMatch != null) {
                        val mins = parseDurationFromGroups(durCur.groupValues[1], durCur.groupValues[2], durCur.groupValues[3])
                        val km = parseDistanceKm(splitDistMatch.groupValues[1], splitDistMatch.groupValues[2])
                        val rem = cleanAddressText(splitDistMatch.groupValues[3])
                        if (mins != null && km != null && mins > 0 && km >= 0.0) {
                            val isDup = pairs.any { it.mins == mins && abs(it.km - km) < 0.001 }
                            if (!isDup) {
                                pairs.add(PairOccurrence(partnerIdx, mins, km, rem))
                            }
                            usedIndexes.add(i)
                            usedIndexes.add(partnerIdx)
                            continue
                        }
                    }
                }
                val distCur = PURE_DIST_REGEX.find(cur) ?: RELAXED_DIST_LINE_REGEX.find(cur)
                val durNext = PURE_DURATION_REGEX.find(next) ?: RELAXED_DURATION_LINE_REGEX.find(next)
                if (distCur != null && durNext != null) {
                    val parts = Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)", RegexOption.IGNORE_CASE).find(cur)
                    val km = if (parts != null) parseDistanceKm(parts.groupValues[1], parts.groupValues[2]) else null
                    val mins = parseDurationFromGroups(durNext.groupValues[1], durNext.groupValues[2], durNext.groupValues[3])
                    if (mins != null && km != null && mins > 0 && km >= 0.0) {
                        val isDup = pairs.any { it.mins == mins && abs(it.km - km) < 0.001 }
                        if (!isDup) {
                            pairs.add(PairOccurrence(i, mins, km, ""))
                        }
                        usedIndexes.add(i)
                        usedIndexes.add(partnerIdx)
                    }
                }
            }
            pairs.sortBy { it.lineIndex }
        }
        return pairs
    }

    fun extractTimeDistancePairsCount(lines: List<String>): Int = extractTimeDistancePairs(lines).size

    private fun extractRating(lines: List<String>): String {
        val starRegex = Regex("(?:★|⭐)\\s*([34][.,]\\d{1,2}|5[.,]0{1,2})")
        val reviewRegex = Regex("\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\s*(?:\\([\\d.,]+\\)|(?:[·•|\\-]\\s*)?\\+?\\d+\\s*corridas)", RegexOption.IGNORE_CASE)

        for (line in lines) {
            starRegex.find(line)?.let { return it.groupValues[1].replace(",", ".") }
            reviewRegex.find(line)?.let { return it.groupValues[1].replace(",", ".") }
        }

        val fallback = Regex("\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\b")
        for (line in lines) {
            val lower = line.lowercase()
            if (lower.contains("/km") || lower.contains("r$") || lower.contains("km") || lower.contains("x")) {
                continue
            }
            fallback.find(line)?.let { return it.groupValues[1].replace(",", ".") }
        }
        return "—"
    }

    private fun extractCategory(packageName: String, lines: List<String>): String {
        val joined = lines.joinToString(" ").lowercase()
        val pkgLower = packageName.lowercase()
        val is99 = DriverSettings.is99Package(packageName) || pkgLower.contains("99")
        if (is99) {
            val dynamicBadge = lines.firstNotNullOfOrNull { line ->
                NINE_NINE_BADGE_LINE_REGEX.find(line.trim())?.groupValues?.getOrNull(1)?.trim()
            }
            val badgeSource = dynamicBadge?.takeIf { it.isNotBlank() && !it.lowercase().contains("corrida") }
            val classifyFrom = (badgeSource ?: joined).lowercase()
            return when {
                classifyFrom.contains("negocia") || classifyFrom.contains("99negocia") -> "Negocia"
                classifyFrom.contains("electric-pro") ||
                    classifyFrom.contains("electric pro") ||
                    classifyFrom.contains("eletric pro") ||
                    classifyFrom.contains("eletric-pro") ||
                    classifyFrom.contains("99 eletric") -> "99 Eletric Pro"
                classifyFrom.contains("pop express") || classifyFrom.contains("pop expresso") || classifyFrom.contains("99pop express") || classifyFrom.contains("99expresso") -> "Pop Express"
                classifyFrom.contains("99turbo") || classifyFrom.contains("pop turbo") || Regex("\\bturbo\\b").containsMatchIn(classifyFrom) -> "99 Turbo"
                classifyFrom.contains("99poupa") || Regex("\\bpoupa\\b").containsMatchIn(classifyFrom) -> "99 Poupa"
                classifyFrom.contains("99moto") || Regex("\\bmoto\\b").containsMatchIn(classifyFrom) -> "99 Moto"
                classifyFrom.contains("99entrega") || classifyFrom.contains("entrega") -> "99 Entrega"
                classifyFrom.contains("99táxi") || classifyFrom.contains("99taxi") || Regex("\\bt[aá]xi\\b").containsMatchIn(classifyFrom) -> "99 Táxi"
                classifyFrom.contains("99mulher") || Regex("\\bmulher\\b").containsMatchIn(classifyFrom) -> "99 Mulher"
                classifyFrom.contains("comfort") || classifyFrom.contains("conforto") -> "99 Comfort"
                classifyFrom.contains("plus") || classifyFrom.contains("99plus") -> "Plus"
                classifyFrom.contains("99pop") || Regex("\\bpop\\b").containsMatchIn(classifyFrom) -> "Pop"
                !badgeSource.isNullOrBlank() -> badgeSource
                else -> "Pop"
            }
        }
        // Ordem importa: checar nomes compostos antes dos simples
        return when {
            (joined.contains("priority") || joined.contains("prioritário") || joined.contains("prioritario")) &&
                joined.contains("exclusivo") -> "Priority"
            joined.contains("priority") || joined.contains("prioritário") || joined.contains("prioritario") -> "Priority"
            joined.contains("uber x") || joined.contains("uberx") -> "Uber X"
            joined.contains("electric-pro") ||
                joined.contains("electric pro") ||
                joined.contains("eletric pro") ||
                joined.contains("eletric-pro") ||
                joined.contains("99 eletric") -> "99 Eletric Pro"
            joined.contains("pop express") || joined.contains("99pop express") -> "Pop Express"
            joined.contains("comfort") -> "Comfort"
            joined.contains("black") -> "Black"
            joined.contains("green") -> "Green"
            joined.contains("flash") -> "Flash"
            joined.contains("uber moto") -> "Uber Moto"
            joined.contains("exclusivo") -> "Exclusivo"
            joined.contains("plus") || joined.contains("99plus") -> "Plus"
            joined.contains("99pop") || Regex("\\bpop\\b").containsMatchIn(joined) -> "Pop"
            packageName == DriverSettings.PACKAGE_UBER -> "Uber X"
            else -> "Padrão"
        }
    }

    private fun looksLikeStreetAddress(text: String): Boolean {
        return STREET_PREFIX_REGEX.containsMatchIn(text.trim())
    }

    private fun looksLikeNewThoroughfare(text: String): Boolean {
        return THOROUGHFARE_PREFIX_REGEX.containsMatchIn(text.trim())
    }

    private fun looksLikeStructuredAddress(text: String): Boolean {
        val cleaned = cleanAddressText(text)
        if (cleaned.length < 6) return false
        if (isAddressNoiseLine(cleaned)) return false
        if (looksLikeStreetAddress(cleaned)) return true
        if (cleaned.contains(",")) {
            val parts = cleaned.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2 && parts[0].length >= 3 && parts[1].length >= 2) {
                val hasDigit = cleaned.any { it.isDigit() }
                val hasDashOrDot = cleaned.contains(" - ") || cleaned.contains(" · ")
                val looksLikeCityOrDistrict = parts.size >= 2 && parts.all { p ->
                    val pl = p.lowercase()
                    pl != "hoje" && pl != "amanhã" && pl != "amanha" && pl != "ontem" && pl != "mais tarde"
                }
                if (hasDigit || hasDashOrDot || looksLikeCityOrDistrict) return true
            }
        }
        return false
    }

    private fun readAddressAfterPair(
        pair: PairOccurrence,
        stopBeforeIndex: Int,
        lines: List<String>
    ): String? {
        var firstPart: String? = null
        var firstPartLineIdx = pair.lineIndex

        val sameLine = pair.sameLineRemainder
        if (sameLine.length >= 4 && !isAddressNoiseLine(sameLine)) {
            firstPart = sameLine
            firstPartLineIdx = pair.lineIndex
        } else {
            val upper = minOf(stopBeforeIndex, lines.size, pair.lineIndex + 6)
            for (i in (pair.lineIndex + 1) until upper) {
                val raw = lines[i]
                if (isPairLine(raw) || isStopActionLine(raw)) break
                val cleaned = cleanAddressText(raw)
                if (cleaned.length < 4 || isAddressNoiseLine(cleaned)) continue
                firstPart = cleaned
                firstPartLineIdx = i
                break
            }
        }

        var merged = firstPart ?: return null

        // Junta até 3 linhas de continuação quebradas (ex: "Sushi Amador Bueno, Avenida" + "Amador Bueno da Veiga, 2652 - Penha de" + "França")
        var curLineIdx = firstPartLineIdx
        repeat(3) {
            val nextIdx = curLineIdx + 1
            if (nextIdx >= stopBeforeIndex || nextIdx >= lines.size) return@repeat
            val nextRaw = lines[nextIdx]
            if (isPairLine(nextRaw) || isStopActionLine(nextRaw)) return@repeat
            val nextClean = cleanAddressText(nextRaw)
            val rawPrevTrim = lines[curLineIdx].trimEnd()
            val prevEndsWithBreak = rawPrevTrim.endsWith(",") ||
                rawPrevTrim.lowercase().endsWith(" de") ||
                rawPrevTrim.lowercase().endsWith(" da") ||
                rawPrevTrim.lowercase().endsWith(" do") ||
                rawPrevTrim.lowercase().endsWith(" das") ||
                rawPrevTrim.lowercase().endsWith(" dos")
            val isContinuation = nextClean.length in 3..65 &&
                !isAddressNoiseLine(nextClean) &&
                !nextClean.equals(merged, ignoreCase = true) &&
                !merged.lowercase().contains(nextClean.lowercase()) &&
                (prevEndsWithBreak || !looksLikeNewThoroughfare(nextClean)) &&
                (merged.length + nextClean.length) <= 150
            if (isContinuation) {
                val sep = if (rawPrevTrim.endsWith(",")) ", " else " "
                val baseNoTrailingComma = merged.trimEnd(',')
                merged = "$baseNoTrailingComma$sep$nextClean".replace(Regex("\\s+,"), ",").replace(Regex("\\s{2,}"), " ").trim()
                curLineIdx = nextIdx
            }
        }

        return merged
    }

    fun parseRideOffer(packageName: String, rawLines: List<String>): RideOffer? {
        if (rawLines.isEmpty()) return null

        val isUber = DriverSettings.isUberPackage(packageName)
        val is99 = DriverSettings.is99Package(packageName)
        val isInDrive = DriverSettings.isInDrivePackage(packageName)

        // Na tela "< Solicitações" da 99, garante ler SEMPRE apenas a 1ª corrida do topo da tela; no 99 Negocia isola só o cartão
        val lines = if (is99) isolate99NegociaCardLines(sliceTop99ListCard(rawLines)) else rawLines
        val joinedAll = lines.joinToString(" ").lowercase()
        val structuredPairs = extractTimeDistancePairs(lines)

        // Taxa R$/km exibida pelo próprio app (ex.: "R$ 2,7/km" inDrive, "Est. de R$3,54/km" Uber, "R$6,78/km" / "R$6,80/km" 99)
        val appDisplayedRatePerKm: Double? = if (isInDrive || isUber || is99) {
            Regex("R\\$\\s*(\\d+(?:[.,]\\d+)?)\\s*/\\s*km", RegexOption.IGNORE_CASE)
                .find(joinedAll)
                ?.groupValues?.getOrNull(1)
                ?.replace(",", ".")
                ?.toDoubleOrNull()
                ?.takeIf { it in 0.3..30.0 }
        } else null

        val hasOfferButton = lines.any { line -> isOfferButtonText(line) }
        val hasAcceptOrPickCta = lines.any { line -> isAcceptOrPickButtonText(line) }
        val hasStrongCard = hasStrongOfferHint(joinedAll, structuredPairs.size, hasAcceptOrPickCta)
        val isMonitoredApp = isUber || is99 || isInDrive
        val appDiagLabel = DriverSettings.appNameFromPackage(packageName)

        val hasInDriveHeader = isInDrive && (
            joinedAll.contains("pedido de viagem") ||
                joinedAll.contains("ofereça sua tarifa") ||
                joinedAll.contains("ofereca sua tarifa") ||
                joinedAll.contains("aceitar por") ||
                ((joinedAll.contains("preço justo") || joinedAll.contains("preco justo")) &&
                    (joinedAll.contains("fechar") || joinedAll.contains("pular")))
            )
        val hasUberHeader = isUber && (
            joinedAll.contains("est. de") ||
                joinedAll.contains("tenho interesse") ||
                joinedAll.contains("corresponder") ||
                joinedAll.contains("radar de viagens") ||
                joinedAll.contains("exclusivo") ||
                joinedAll.contains("priority") ||
                joinedAll.contains("prioritário") ||
                joinedAll.contains("prioritario") ||
                joinedAll.contains("uberx") ||
                joinedAll.contains("uber x") ||
                joinedAll.contains("comfort") ||
                joinedAll.contains("black") ||
                joinedAll.contains("green") ||
                joinedAll.contains("uber moto") ||
                joinedAll.contains("uber flash") ||
                joinedAll.contains("flash") ||
                joinedAll.contains("uber pet") ||
                joinedAll.contains("uber bag") ||
                joinedAll.contains("uber taxi") ||
                joinedAll.contains("uber táxi") ||
                joinedAll.contains("uber teens") ||
                joinedAll.contains("uber elétrico") ||
                joinedAll.contains("uber eletrico") ||
                joinedAll.contains("viagem longa") ||
                joinedAll.contains("incluído") ||
                joinedAll.contains("incluido") ||
                joinedAll.contains("dinâmica incluída") ||
                joinedAll.contains("dinamica incluida") ||
                joinedAll.contains("preço dinâmico") ||
                joinedAll.contains("preco dinamico")
            )
        val hasStrongOfferProof = hasAcceptOrPickCta ||
            (structuredPairs.size >= 2 && (appDisplayedRatePerKm != null || (is99 && is99OfferText(joinedAll))))

        // Permite corridas encadeadas (ex.: nova oferta com botão Aceitar/Escolher ou cartaz completo com R$/km e 2 trechos sobre tela em rota)
        val isInTripScreen = IN_TRIP_BLOCK_KEYWORDS.any { joinedAll.contains(it) } && !hasStrongOfferProof
        if (isInTripScreen) {
            if (isMonitoredApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_parse_intrip",
                    tag = "${appDiagLabel.uppercase()}_PARSER",
                    message = "Oferta $appDiagLabel descartada: tela em viagem/navegação sem botão de nova oferta (txt=${compactTextsPreview(lines)})",
                    minIntervalMs = 3_000L
                )
            }
            return null
        }

        // Bloqueia terminantemente telas de valor acumulado do dia / ganhos / resumo sem oferta real
        val isDailyEarningsScreen = DAILY_EARNINGS_SCREEN_BLOCK_KEYWORDS.any { joinedAll.contains(it) } && !hasStrongOfferProof
        val hasDailyPillOnly = lines.any { EARNINGS_PILL_ARROW_REGEX.matches(it) } &&
            !hasOfferButton && !hasAcceptOrPickCta && appDisplayedRatePerKm == null
        if (isDailyEarningsScreen || hasDailyPillOnly) {
            if (isMonitoredApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_parse_daily_earnings",
                    tag = "${appDiagLabel.uppercase()}_PARSER",
                    message = "Tela $appDiagLabel bloqueada: valor acumulado do dia / ganhos (sem oferta real)",
                    minIntervalMs = 3_500L
                )
            }
            return null
        }

        val has99ListHeader = is99 && (
            joinedAll.contains("escolha uma") ||
                ((joinedAll.contains("solicitações") || joinedAll.contains("solicitacoes")) &&
                    (structuredPairs.isNotEmpty() || hasAcceptOrPickCta))
            )
        val has99Offer = is99 && (
            is99OfferText(joinedAll) ||
                has99CategoryBadge(joinedAll) ||
                hasOfferButton ||
                hasAcceptOrPickCta ||
                joinedAll.contains("prioritário") ||
                joinedAll.contains("prioritario") ||
                (joinedAll.contains("corridas") && joinedAll.contains("/km")) ||
                joinedAll.contains("/km") ||
                appDisplayedRatePerKm != null
            )
        val hasIdleUiMarkers = !hasStrongOfferProof && structuredPairs.isEmpty() && IDLE_SCREEN_MARKERS.any { joinedAll.contains(it) }
        if (hasIdleUiMarkers) {
            if (isMonitoredApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_parse_idle",
                    tag = "${appDiagLabel.uppercase()}_PARSER",
                    message = "Tela $appDiagLabel bloqueada: painel/campanha/recompensas sem oferta real",
                    minIntervalMs = 3_500L
                )
            }
            return null
        }
        val hasLooseDistAndTime = (is99 || isUber || isInDrive) &&
            DIST_WORD_REGEX.containsMatchIn(joinedAll) &&
            TIME_WORD_REGEX.containsMatchIn(joinedAll)
        val has99PopupHeader = is99 && (
            has99Offer ||
                (structuredPairs.size >= 2 && (
                    has99CategoryBadge(joinedAll) ||
                        extractRating(lines) != "—" ||
                        joinedAll.contains("novo") ||
                        lines.any { looksLikeStreetAddress(cleanAddressText(it)) }
                )) ||
                (hasLooseDistAndTime && (
                    extractRating(lines) != "—" ||
                        lines.any { looksLikeStreetAddress(cleanAddressText(it)) }
                ))
            )

        // Exige estritamente estrutura de cartaz de oferta (nunca lê telas paradas sem oferta)
        if (isUber) {
            val validUber = (hasOfferButton || hasStrongCard || hasUberHeader) &&
                (structuredPairs.isNotEmpty() || (appDisplayedRatePerKm != null && lines.any { looksLikeStreetAddress(cleanAddressText(it)) }))
            if (!validUber) {
                ClickCertoDiagLog.logThrottled(
                    key = "Uber_parse_invalid",
                    tag = "UBER_PARSER",
                    message = "Oferta Uber descartada: estrutura inválida (btn=$hasOfferButton, strong=$hasStrongCard, header=$hasUberHeader, pares=${structuredPairs.size}, rateKm=${appDisplayedRatePerKm != null}, txt=${compactTextsPreview(lines)})",
                    minIntervalMs = 3_000L
                )
                return null
            }
        } else if (isInDrive) {
            val validInDrive = (hasOfferButton || hasInDriveHeader || hasStrongCard) &&
                (structuredPairs.isNotEmpty() || appDisplayedRatePerKm != null)
            if (!validInDrive) {
                ClickCertoDiagLog.logThrottled(
                    key = "InDrive_parse_invalid",
                    tag = "INDRIVE_PARSER",
                    message = "Oferta InDrive descartada: estrutura inválida (btn=$hasOfferButton, strong=$hasStrongCard, header=$hasInDriveHeader, pares=${structuredPairs.size}, rateKm=${appDisplayedRatePerKm != null}, txt=${compactTextsPreview(lines)})",
                    minIntervalMs = 3_000L
                )
                return null
            }
        } else if (is99) {
            val valid99 = (hasOfferButton || hasStrongCard || has99PopupHeader || has99ListHeader) &&
                (structuredPairs.isNotEmpty() || hasLooseDistAndTime)
            if (!valid99) {
                ClickCertoDiagLog.logThrottled(
                    key = "99_parse_invalid",
                    tag = "99_PARSER",
                    message = "Oferta 99 descartada: estrutura inválida (btn=$hasOfferButton, strong=$hasStrongCard, popup=$has99PopupHeader, list=$has99ListHeader, pares=${structuredPairs.size}, rateKm=${appDisplayedRatePerKm != null}, dist+min=$hasLooseDistAndTime, txt=${compactTextsPreview(lines)})",
                    minIntervalMs = 3_000L
                )
                return null
            }
        } else {
            val validOther = (hasOfferButton || hasStrongCard) && structuredPairs.isNotEmpty()
            if (!validOther) return null
        }

        // No inDrive e em qualquer cartão da 99 (Negocia, Pop, Plus, Moto, Entrega, etc.), corta antes de "Ofereça sua tarifa" / "Aceitar por" para ignorar botões de contraproposta
        val fareSearchLines = if (isInDrive || is99) {
            val aceitarPorIdx = lines.indexOfFirst { l ->
                val ll = l.lowercase()
                ll.contains("aceitar por")
            }
            val oferecaIdx = lines.indexOfFirst { l ->
                val ll = l.lowercase()
                ll.contains("ofereça sua tarifa") || ll.contains("ofereca sua tarifa")
            }
            val primaryCut = when {
                aceitarPorIdx in 1 until (oferecaIdx.takeIf { it > 0 } ?: Int.MAX_VALUE) -> aceitarPorIdx
                oferecaIdx > 0 -> oferecaIdx
                else -> lines.indexOfFirst { l -> l.lowercase().contains("ofereça") || l.lowercase().contains("ofereca") }
            }
            if (primaryCut > 0) {
                val aboveCut = lines.subList(0, primaryCut)
                if (extractMainFareOccurrences(aboveCut).isNotEmpty()) {
                    aboveCut
                } else {
                    lines
                }
            } else {
                lines
            }
        } else lines

        val fareOccurrences = extractMainFareOccurrences(fareSearchLines)
            .ifEmpty { extractMainFareOccurrences(lines) }
        if (fareOccurrences.isEmpty()) {
            if (isMonitoredApp) {
                ClickCertoDiagLog.logThrottled(
                    key = "${appDiagLabel}_parse_no_fare",
                    tag = "${appDiagLabel.uppercase()}_PARSER",
                    message = "Oferta $appDiagLabel descartada: nenhum valor R$ principal (linhas=${lines.size}, txt=${compactTextsPreview(lines)})",
                    minIntervalMs = 3_000L
                )
            }
            return null
        }

        // Seleciona o valor do próprio cartaz:
        // - Na 99, exige ancoragem estrita ao valor principal do cartão ("R$/km" ao lado/abaixo) e descarta outros R$
        // - No inDrive, sempre o 1º valor principal antes dos botões R$ 33 / R$ 36
        val chosenFare = when {
            is99 -> {
                val strict99 = selectStrict99Fare(
                    lines = fareSearchLines,
                    fareOccurrences = fareOccurrences,
                    structuredPairs = structuredPairs,
                    appDisplayedRatePerKm = appDisplayedRatePerKm
                )
                if (strict99 == null) {
                    ClickCertoDiagLog.logThrottled(
                        key = "99_parse_unanchored_fare",
                        tag = "99_PARSER",
                        message = "Oferta 99 descartada: nenhum R$ principal ancorado ao cartão/R$/km (candidatos=${fareOccurrences.map { it.value }}, rateKm=$appDisplayedRatePerKm)",
                        minIntervalMs = 3_000L
                    )
                    return null
                }
                strict99
            }
            isInDrive || structuredPairs.isEmpty() -> fareOccurrences.first()
            else -> {
                val firstPairIdx = structuredPairs[0].lineIndex
                val fareBeforePair = fareOccurrences.filter { it.lineIndex in maxOf(0, firstPairIdx - 32) until firstPairIdx }
                when {
                    structuredPairs.size >= 4 -> fareOccurrences.first()
                    fareBeforePair.isNotEmpty() -> fareBeforePair.last()
                    else -> fareOccurrences.first()
                }
            }
        }
        val fareBRL = chosenFare.value
        if (fareBRL <= 0.0) {
            if (is99) {
                ClickCertoDiagLog.logThrottled(
                    key = "99_parse_bad_fare",
                    tag = "99_PARSER",
                    message = "Oferta 99 descartada: valor R$ inválido ($fareBRL)",
                    minIntervalMs = 3_000L
                )
            }
            return null
        }

        val pickupKm: Double
        val tripKm: Double
        val pickupMin: Int
        val tripMin: Int
        var metricsEstimated = false

        val approxPickupKm = Regex("~\\s*(\\d+(?:[.,]\\d+)?)\\s*(km|m)", RegexOption.IGNORE_CASE)
            .find(joinedAll)
            ?.let { m -> parseDistanceKm(m.groupValues[1], m.groupValues[2]) }

        if (structuredPairs.size >= 2) {
            val firstPair = structuredPairs[0]
            val secondPair = structuredPairs[1]
            // No inDrive, o selo verde (viagem) pode aparecer à esquerda/acima do selo azul (embarque):
            // usa "~X km" do cartão para identificar com precisão qual selo é o embarque e qual é a viagem.
            if (isInDrive && approxPickupKm != null) {
                val d0 = abs(firstPair.km - approxPickupKm)
                val d1 = abs(secondPair.km - approxPickupKm)
                val pickupPair = if (d1 + 0.05 < d0) secondPair else firstPair
                val tripPair = if (pickupPair === firstPair) secondPair else firstPair
                pickupMin = pickupPair.mins
                pickupKm = pickupPair.km
                tripMin = tripPair.mins
                tripKm = tripPair.km
            } else {
                pickupMin = firstPair.mins
                pickupKm = firstPair.km
                tripMin = secondPair.mins
                tripKm = secondPair.km
            }
        } else if (appDisplayedRatePerKm != null &&
            (isInDrive || structuredPairs.isNotEmpty() || approxPickupKm != null)
        ) {
            metricsEstimated = true
            val singlePair = structuredPairs.getOrNull(0)
            val estimatedTotalKm = (fareBRL / appDisplayedRatePerKm).coerceIn(1.0, 200.0)
            if (singlePair != null && approxPickupKm != null && singlePair.km > approxPickupKm + 1.0) {
                // O único par visível é o da viagem; embarque vem de "~X km"
                pickupKm = approxPickupKm
                tripKm = singlePair.km
                pickupMin = estimateLegMinutes(pickupKm, isPickup = true)
                tripMin = singlePair.mins
            } else if ((isUber || is99) && singlePair != null && estimatedTotalKm > singlePair.km + 0.3) {
                // Uber/99 mostra apenas 1 dos 2 trechos + "Est. de R$X/km": estima o trecho faltante pela taxa total exibida
                val remainderKm = (estimatedTotalKm - singlePair.km).coerceAtLeast(0.3)
                if (singlePair.km <= 3.5 && singlePair.mins <= 12 && remainderKm > singlePair.km) {
                    pickupKm = singlePair.km
                    pickupMin = singlePair.mins
                    tripKm = remainderKm
                    tripMin = estimateLegMinutes(tripKm, isPickup = false)
                } else {
                    pickupKm = remainderKm
                    pickupMin = estimateLegMinutes(pickupKm, isPickup = true)
                    tripKm = singlePair.km
                    tripMin = singlePair.mins
                }
            } else {
                val resolvedPickupKm = approxPickupKm ?: singlePair?.km ?: 1.0
                if (resolvedPickupKm >= estimatedTotalKm - 0.5) {
                    pickupKm = 0.0
                    tripKm = maxOf(resolvedPickupKm, estimatedTotalKm)
                    pickupMin = 0
                    tripMin = singlePair?.mins ?: estimateLegMinutes(tripKm, isPickup = false)
                } else {
                    pickupKm = resolvedPickupKm
                    tripKm = (estimatedTotalKm - resolvedPickupKm).coerceAtLeast(0.5)
                    pickupMin = singlePair?.mins ?: estimateLegMinutes(pickupKm, isPickup = true)
                    tripMin = estimateLegMinutes(tripKm, isPickup = false)
                }
            }
        } else {
            val safeText = lines.filter { line ->
                val lower = line.lowercase()
                !lower.contains("para retirada") &&
                    !lower.contains("/km") &&
                    !lower.contains("/hr") &&
                    !lower.contains("/h") &&
                    !lower.contains("espera média") &&
                    !lower.contains("espera media") &&
                    !lower.contains("viagem longa") &&
                    !lower.contains("mais de 45") &&
                    !lower.contains("tarifa base") &&
                    !lower.contains("est. de") &&
                    !lower.contains("chegue antes") &&
                    !(lower.trim().endsWith(".") && Regex("^\\d+\\s*(?:min|seg|h)\\.$", RegexOption.IGNORE_CASE).matches(lower.trim()))
            }.joinToString(" | ")

            val distancesKm = mutableListOf<Double>()
            DIST_WORD_REGEX
                .findAll(safeText)
                .forEach { match ->
                    val numAndUnit = Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)", RegexOption.IGNORE_CASE).find(match.value)
                        ?: return@forEach
                    val km = parseDistanceKm(numAndUnit.groupValues[1], numAndUnit.groupValues[2]) ?: return@forEach
                    if (km > 0.0) distancesKm.add(km)
                }

            val timesMin = mutableListOf<Int>()
            Regex(DURATION_PATTERN, RegexOption.IGNORE_CASE)
                .findAll(safeText)
                .forEach { m ->
                    val mins = parseDurationFromGroups(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    if (mins != null && mins > 0) timesMin.add(mins)
                }

            val singlePair = structuredPairs.getOrNull(0)
            if (singlePair != null) {
                val otherDist = distancesKm.firstOrNull { abs(it - singlePair.km) > 0.02 }
                val otherTime = timesMin.firstOrNull { it != singlePair.mins }
                if (otherDist == null || otherTime == null) metricsEstimated = true
                if (singlePair.km <= 3.5 && singlePair.mins <= 12) {
                    pickupKm = singlePair.km
                    pickupMin = singlePair.mins
                    tripKm = otherDist ?: 4.5
                    tripMin = otherTime ?: estimateLegMinutes(tripKm, isPickup = false)
                } else {
                    pickupKm = otherDist ?: 0.8
                    pickupMin = otherTime ?: estimateLegMinutes(pickupKm, isPickup = true)
                    tripKm = singlePair.km
                    tripMin = singlePair.mins
                }
            } else {
                if (is99 && (distancesKm.isEmpty() || timesMin.isEmpty())) {
                    ClickCertoDiagLog.logThrottled(
                        key = "99_parse_missing_metrics",
                        tag = "99_PARSER",
                        message = "Oferta 99 descartada: km/min ausentes (dist=${distancesKm.size}, min=${timesMin.size}) — sem valores fictícios",
                        minIntervalMs = 3_000L
                    )
                    return null
                }
                if (distancesKm.size < 2 || timesMin.size < 2) metricsEstimated = true
                pickupKm = distancesKm.getOrElse(0) { 0.8 }
                tripKm = distancesKm.getOrElse(1) { distancesKm.getOrElse(0) { 4.5 } }
                pickupMin = timesMin.getOrElse(0) { 3 }
                tripMin = timesMin.getOrElse(1) { timesMin.getOrElse(0) { 12 } }
            }
        }

        val rating = extractRating(lines)

        // 1) Extração posicional exata logo após os pares tempo/distância (Uber e 99)
        var originFromPairs: String? = null
        var destFromPairs: String? = null
        val stopsFromPairs = mutableListOf<String>()
        if (!isInDrive && structuredPairs.isNotEmpty()) {
            val pairAddrs = mutableListOf<String?>()
            for (idx in structuredPairs.indices) {
                val endIdx = structuredPairs.getOrNull(idx + 1)?.lineIndex ?: lines.size
                pairAddrs.add(readAddressAfterPair(structuredPairs[idx], endIdx, lines))
            }
            val validPairAddrs = pairAddrs.filterNotNull()
                .map { it.trim() }
                .filter { it.length >= 6 && !isAddressNoiseLine(it) }
                .distinctBy { it.lowercase(java.util.Locale.ROOT) }
            if (validPairAddrs.size >= 3) {
                originFromPairs = validPairAddrs.first()
                destFromPairs = validPairAddrs.last()
                validPairAddrs.subList(1, validPairAddrs.size - 1)
                    .filter { looksLikeStructuredAddress(it) || looksLikeStreetAddress(it) }
                    .take(3)
                    .forEach { stopsFromPairs.add(it) }
            } else {
                originFromPairs = pairAddrs.getOrNull(0)
                destFromPairs = pairAddrs.getOrNull(1)
            }
        }

        // 2) Fallback (e método principal no inDrive, onde os selos A/B ficam no mapa acima do cartão):
        // linhas estruturadas de endereço (sem ruído de UI, nome de passageiro ou rótulos do mapa como "Shopping Penha")
        fun collectStructuredCandidates(srcLines: List<String>): List<String> {
            val out = mutableListOf<String>()
            val seen = mutableSetOf<String>()
            var i = 0
            while (i < srcLines.size) {
                val rawLine = srcLines[i]
                if (isNoiseLine(rawLine) || rawLine.contains("R$")) {
                    i++
                    continue
                }
                val cleaned = cleanAddressText(rawLine)
                if (cleaned.length <= 6 || !looksLikeStructuredAddress(cleaned)) {
                    i++
                    continue
                }
                var merged = cleaned
                var consumedNext = false
                if (isInDrive && i + 1 < srcLines.size) {
                    val nextRaw = srcLines[i + 1]
                    if (!isPairLine(nextRaw) && !isStopActionLine(nextRaw) && !nextRaw.contains("R$")) {
                        val nextClean = cleanAddressText(nextRaw)
                        val isParenContinuation = nextClean.startsWith("(") ||
                            (Regex(",\\s*[A-Za-zÀ-ÿ\\s]+-\\s*[A-Z]{2}\\b|\\b\\d{5}-\\d{3}\\b").containsMatchIn(nextClean) &&
                                !looksLikeStreetAddress(nextClean))
                        if (isParenContinuation &&
                            nextClean.length in 3..70 &&
                            !isAddressNoiseLine(nextClean) &&
                            !looksLikeStreetAddress(nextClean) &&
                            (merged.length + nextClean.length) <= 130
                        ) {
                            merged = "$merged $nextClean".replace(Regex("\\s{2,}"), " ").trim()
                            consumedNext = true
                        }
                    }
                }
                val key = merged.lowercase()
                if (seen.add(key)) {
                    out.add(merged)
                }
                i += if (consumedNext) 2 else 1
            }
            return out
        }

        val fallbackCandidates = if (isInDrive) {
            val startIdx = (chosenFare.lineIndex + 1).coerceAtMost(lines.size)
            val endIdx = lines.indexOfFirst { l ->
                val ll = l.lowercase()
                ll.contains("ofereça sua tarifa") || ll.contains("ofereca sua tarifa") || ll.contains("aceitar por")
            }.let { if (it > startIdx) it else lines.size }
            val sheetLines = lines.subList(startIdx, endIdx)
            val sheetCandidates = collectStructuredCandidates(sheetLines)
            if (sheetCandidates.size >= 2) sheetCandidates else {
                (sheetCandidates + collectStructuredCandidates(lines)).distinctBy { it.lowercase() }
            }
        } else {
            collectStructuredCandidates(lines)
        }

        val joinedLowerAll = lines.joinToString(" | ").lowercase(java.util.Locale.ROOT)
        val hasStopFlag = detectIntermediateStop(lines, joinedLowerAll)

        val origin = if (isInDrive) {
            fallbackCandidates.getOrNull(0)
                ?: originFromPairs
                ?: "Embarque detectado na tela"
        } else {
            originFromPairs
                ?: fallbackCandidates.getOrNull(0)
                ?: "Embarque detectado na tela"
        }

        val dest = if (isInDrive) {
            if (hasStopFlag && fallbackCandidates.size >= 3) {
                fallbackCandidates.last().takeIf { !it.equals(origin, ignoreCase = true) }
                    ?: fallbackCandidates.firstOrNull { !it.equals(origin, ignoreCase = true) }
                    ?: "Destino detectado na tela"
            } else {
                fallbackCandidates.firstOrNull { !it.equals(origin, ignoreCase = true) }
                    ?: destFromPairs?.takeIf { !it.equals(origin, ignoreCase = true) }
                    ?: "Destino detectado na tela"
            }
        } else {
            when {
                destFromPairs != null && !destFromPairs.equals(origin, ignoreCase = true) -> destFromPairs
                hasStopFlag && fallbackCandidates.size >= 3 -> fallbackCandidates.last().takeIf { !it.equals(origin, ignoreCase = true) }
                    ?: fallbackCandidates.firstOrNull { !it.equals(origin, ignoreCase = true) }
                    ?: "Destino detectado na tela"
                else -> fallbackCandidates.firstOrNull { !it.equals(origin, ignoreCase = true) }
                    ?: "Destino detectado na tela"
            }
        }

        val stopAddresses = mutableListOf<String>()
        val seenStops = mutableSetOf(
            origin.trim().lowercase(java.util.Locale.ROOT),
            dest.trim().lowercase(java.util.Locale.ROOT)
        )
        fun addStopCandidate(raw: String) {
            val clean = raw.trim()
            if (clean.length < 6 || isAddressNoiseLine(clean)) return
            val key = clean.lowercase(java.util.Locale.ROOT)
            if (seenStops.add(key) && stopAddresses.size < 3) {
                stopAddresses.add(clean)
            }
        }
        if (stopsFromPairs.isNotEmpty()) {
            stopsFromPairs.forEach { addStopCandidate(it) }
        } else if (hasStopFlag && fallbackCandidates.size >= 3) {
            fallbackCandidates.subList(1, fallbackCandidates.size - 1).forEach { addStopCandidate(it) }
        }

        val region = RideCalculator.extractRegion(origin)
        val category = extractCategory(packageName, lines)

        val hasIntermediateStop = hasStopFlag || stopAddresses.isNotEmpty()
        val isCashPayment = detectCashPayment(joinedLowerAll)
        val hasToll = detectTollIncluded(joinedLowerAll)
        val intermunicipalCity = SpIntermunicipalHelper.detectCityOutsideSaoPaulo(dest).orEmpty()
        val isIntermunicipal = intermunicipalCity.isNotBlank()
        val rawJoinedLower = if (is99) rawLines.joinToString(" ").lowercase(java.util.Locale.ROOT) else ""
        val preferBottomPopup = is99 && (
            is99SolicitacoesListLayout(packageName, joinedLowerAll) ||
                is99SolicitacoesListLayout(packageName, rawJoinedLower)
            )

        if (is99) {
            ClickCertoDiagLog.logThrottled(
                key = "99_parse_ok",
                tag = "99_PARSER",
                message = "Oferta 99 ACEITA: R$ ${String.format(java.util.Locale.US, "%.2f", fareBRL)} | busca=${String.format(java.util.Locale.US, "%.1f", pickupKm)}km/${pickupMin}m | viagem=${String.format(java.util.Locale.US, "%.1f", tripKm)}km/${tripMin}m | pares=${structuredPairs.size} | cat=$category | stop=$hasIntermediateStop (${stopAddresses.size}) | cash=$isCashPayment | toll=$hasToll | outSp=$isIntermunicipal | bottom=$preferBottomPopup | orig=${origin.take(26)} | dest=${dest.take(26)}",
                minIntervalMs = 2_000L
            )
        }

        return RideOffer(
            id = "${packageName}_${System.currentTimeMillis() / 4000}",
            packageName = packageName,
            appName = DriverSettings.appNameFromPackage(packageName),
            fareBRL = fareBRL,
            pickupDistanceKm = pickupKm,
            pickupTimeMin = pickupMin,
            tripDistanceKm = tripKm,
            tripTimeMin = tripMin,
            originAddress = origin,
            destinationAddress = dest,
            originRegion = region,
            passengerRating = rating,
            timestamp = System.currentTimeMillis(),
            category = category,
            metricsEstimated = metricsEstimated,
            hasIntermediateStop = hasIntermediateStop,
            isCashPayment = isCashPayment,
            hasToll = hasToll,
            isIntermunicipal = isIntermunicipal,
            intermunicipalCity = intermunicipalCity,
            stopAddresses = stopAddresses,
            preferBottomPopup = preferBottomPopup
        )
    }

    fun is99SolicitacoesListLayout(packageName: String, rawText: String): Boolean {
        if (!DriverSettings.is99Package(packageName) || rawText.isBlank()) return false
        val normalized = java.text.Normalizer.normalize(rawText, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase(java.util.Locale.ROOT)
        return normalized.contains("solicitacoes") ||
            normalized.contains("solicitacoe") ||
            normalized.contains("solicitaco") ||
            normalized.contains("escolha uma") ||
            normalized.contains("escolha um") ||
            normalized.contains("tudo por enquanto") ||
            Regex("\\b(?:escolher|escolhe|escother|escolhcr)\\b").containsMatchIn(normalized)
    }

    private fun detectIntermediateStop(lines: List<String>, joinedLower: String): Boolean {
        if (joinedLower.contains("sem parada") || joinedLower.contains("0 parada")) return false
        if (joinedLower.contains("com parada") ||
            joinedLower.contains("parada intermedi") ||
            joinedLower.contains("parada(s)") ||
            joinedLower.contains("taxa de parada") ||
            joinedLower.contains("múltiplas paradas") ||
            joinedLower.contains("multiplas paradas")
        ) {
            return true
        }
        val numStopRegex = Regex("\\b[1-9]\\s+paradas?\\b")
        return lines.any { line ->
            val l = line.lowercase(java.util.Locale.ROOT).trim()
            if (l.contains("parada inglesa") || l.contains("parada de taipas") || l.contains("parada pinto")) {
                false
            } else {
                numStopRegex.containsMatchIn(l) || l == "parada" || l == "paradas"
            }
        }
    }

    private fun detectCashPayment(joinedLower: String): Boolean {
        if (joinedLower.contains("sem dinheiro") || joinedLower.contains("não aceita dinheiro") || joinedLower.contains("nao aceita dinheiro")) {
            return false
        }
        return joinedLower.contains("pagamento em dinheiro") ||
            joinedLower.contains("receber em dinheiro") ||
            joinedLower.contains("pagar em dinheiro") ||
            joinedLower.contains("em espécie") ||
            joinedLower.contains("em especie") ||
            joinedLower.contains("troco para") ||
            Regex("\\bdinheiro\\b").containsMatchIn(joinedLower) ||
            Regex("\\bcash\\b").containsMatchIn(joinedLower)
    }

    private fun detectTollIncluded(joinedLower: String): Boolean {
        if (joinedLower.contains("sem pedágio") || joinedLower.contains("sem pedagio")) return false
        return joinedLower.contains("pedágio") || joinedLower.contains("pedagio")
    }

    /**
     * Estima tempo de trecho por faixa de distância quando os selos reais do mapa não estão disponíveis.
     * Evita superestimar viagens rodoviárias longas com velocidade urbana lenta (~24 km/h).
     */
    private fun estimateLegMinutes(km: Double, isPickup: Boolean): Int {
        val safeKm = km.coerceAtLeast(0.1)
        val rawMinutes = if (isPickup) {
            if (safeKm <= 4.0) {
                safeKm * 2.2
            } else {
                8.8 + (safeKm - 4.0) * 1.25
            }
        } else {
            when {
                safeKm <= 10.0 -> safeKm * 2.2
                safeKm <= 25.0 -> 22.0 + (safeKm - 10.0) * 1.6
                else -> 46.0 + (safeKm - 25.0) * 1.15
            }
        }
        val minVal = if (isPickup) 1 else 3
        val maxVal = if (isPickup) 35 else 180
        return rawMinutes.toInt().coerceIn(minVal, maxVal)
    }
}

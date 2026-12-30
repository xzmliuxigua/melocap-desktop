package com.liverec.desktop.translate

import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.AsrSlotConfig
import com.liverec.desktop.data.EngineSlotConfig
import com.liverec.desktop.data.SubtitleModelConfig

enum class EngineCategory(val label: String) {
    API_PAID("商业 API"),
    OPEN_SOURCE("开源 / 免密"),
}

enum class ThinkingOffStyle {
    THINKING_OBJECT,
    REASONING_EFFORT,
    NONE,
}

enum class OpenSourceMode {
    OLLAMA_LAN,
    KEYLESS_FREE,
    PASSTHROUGH_NONE,
}

data class TranslationProviderSpec(
    val id: String,
    val name: String,
    val shortName: String,
    val badgeText: String,
    val brandColorLong: Long,
    val categoryBadge: String,
    val developer: String,
    val highlight: String,
    val costDesc: String,
    val suitableScenarios: String,
    val detailText: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val recommendedModels: List<String>,
    val keyUrl: String,
    val keyGuideSteps: List<String>,
    val supportsThinkingToggle: Boolean = false,
    val thinkingOffStyle: ThinkingOffStyle = ThinkingOffStyle.NONE,
    val hasRecommendedDropdown: Boolean = false,
)

data class OpenSourceTranslationSpec(
    val id: String,
    val name: String,
    val shortName: String,
    val badgeText: String,
    val brandColorLong: Long,
    val categoryBadge: String,
    val developer: String,
    val highlight: String,
    val costDesc: String,
    val suitableScenarios: String,
    val detailText: String,
    val mode: OpenSourceMode,
    val defaultBaseUrl: String = "",
    val defaultModel: String = "",
    val ollamaCommand: String = "",
    val modelScopeUrl: String = "",
    val hfMirrorUrl: String = "",
    val guideSteps: List<String> = emptyList(),
)

data class CloudAsrSpec(
    val engine: AsrEngine,
    val name: String,
    val shortName: String,
    val badgeText: String,
    val brandColorLong: Long,
    val categoryBadge: String,
    val developer: String,
    val highlight: String,
    val costDesc: String,
    val suitableScenarios: String,
    val detailText: String,
    val defaultEndpoint: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val keyUrl: String,
    val guideSteps: List<String>,
    val needsAppId: Boolean = false,
    val supportsWorkspaceId: Boolean = false,
)

enum class ModelAvailability(val label: String) {
    AVAILABLE("可用"),
    RETIRED("已下线"),
    BAD_KEY("密钥无效"),
    NO_BALANCE("余额不足"),
    RATE_LIMITED("限流"),
    UNKNOWN("未知"),
    UNREACHABLE("不可达"),
    ;

    companion object {
        private val MODEL_MISSING_MARKERS = listOf(
            "model_not_found",
            "no longer available",
            "not exist",
            "does not exist",
            "unknown model",
            "invalid model",
            "model not found",
            "不存在的模型",
            "模型不存在",
        )

        fun fromHttp(code: Int, body: String): ModelAvailability = when {
            code in 200..299 -> AVAILABLE
            code == 401 || code == 403 -> BAD_KEY
            code == 402 -> NO_BALANCE
            code == 404 -> RETIRED
            code == 429 -> RATE_LIMITED
            code == 400 && MODEL_MISSING_MARKERS.any { body.lowercase().contains(it) } -> RETIRED
            else -> UNKNOWN
        }
    }
}

data class ModelProbe(
    val availability: ModelAvailability,
    val detail: String = "",
)

data class ModelCheck(
    val probes: Map<String, ModelProbe> = emptyMap(),
    val discovered: List<String> = emptyList(),
)

object ModelListFilter {
    private val NON_CHAT_MARKERS = listOf(
        "image", "imagen", "tts", "audio", "live", "embedding", "aqa", "veo",
        "video", "rerank", "moderation", "cogview", "cogvideo", "charglm",
        "vision", "whisper", "speech", "realtime",
    )

    fun isChatModel(id: String): Boolean {
        val lower = id.trim().lowercase()
        if (lower.isEmpty()) return false
        if (lower.contains("translate") || lower.contains("-mt") || lower.contains("_mt")) {
            return true
        }
        return NON_CHAT_MARKERS.none { lower.contains(it) }
    }
}

object ModelPresets {
    val RECOMMENDED_COMPAT_MODELS = listOf(
        "qwen2.5:7b",
        "qwen2.5:3b",
        "qwen2.5:1.5b",
        "deepseek-r1:7b",
        "deepseek-r1:1.5b",
        "Qwen/Qwen2.5-7B-Instruct",
        "deepseek-ai/DeepSeek-R1-Distill-Qwen-7B",
        "qwen-plus",
        "qwen-turbo",
        "qwen-mt-turbo",
        "gpt-4o-mini",
    )

    private val BY_ENGINE: Map<String, List<String>> = mapOf(
        "DEEPSEEK" to listOf("deepseek-v4-flash", "deepseek-v4-pro", "deepseek-chat", "deepseek-reasoner"),
        "ZHIPU" to listOf("glm-4-flash", "glm-4-air", "glm-4-plus", "glm-5"),
        "GEMINI" to listOf("gemini-3.8-flash", "gemini-3.7-flash", "gemini-2.5-flash"),
        "SILICONFLOW" to listOf(
            "Qwen/Qwen2.5-7B-Instruct",
            "deepseek-ai/DeepSeek-V3",
            "deepseek-ai/DeepSeek-R1",
            "THUDM/glm-4-9b-chat",
            "Pro/deepseek-ai/DeepSeek-V3",
            "internlm/internlm2_5-7b-chat",
        ),
        "ALIDASHSCOPE" to listOf(
            "qwen-plus",
            "qwen-turbo",
            "qwen-max",
            "qwen-mt-turbo",
            "qwen-mt-plus",
        ),
        "OPENAI_CUSTOM" to RECOMMENDED_COMPAT_MODELS,
        "HY_MT3" to listOf(
            "hy-mt3:1.8b",
            "hy-mt3:7b",
            "hy-mt3:30b-a3b",
            "hf.co/tencent/Hy-MT3-1.8B-GGUF:Q4_K_M",
            "hf.co/tencent/Hy-MT3-7B-GGUF:Q4_K_M",
        ),
        "SAKURA" to listOf("sakura:14b", "sakura:7b", "sakura-14b-qwen3-v1.5", "sakura-7b-qwen2.5-v1.0"),
        "TRANSLATE_GEMMA" to listOf("translategemma:4b", "translategemma:12b", "translategemma:27b"),
        "SEED_X" to listOf("seed-x:7b", "seed-x-ppo-7b"),
        "QWEN_LOCAL" to listOf("qwen3:8b", "qwen3:4b", "qwen3:14b", "qwen2.5:7b"),
        "NLLB_200" to listOf("nllb-200", "nllb-200-distilled-600M"),
        "HUNYUAN" to listOf("hunyuan-turbo", "hunyuan-lite"),
    )

    fun forEngine(id: String): List<String> = BY_ENGINE[canonicalTranslationId(id)].orEmpty()

    fun visible(id: String, discovered: List<String>): List<String> {
        val presets = forEngine(id)
        val extra = discovered
            .filter { it.isNotBlank() && it !in presets && ModelListFilter.isChatModel(it) }
            .distinct()
            .sorted()
        return presets + extra
    }

    fun canonicalTranslationId(raw: String): String = when (raw.trim().uppercase()) {
        "QWEN" -> "ALIDASHSCOPE"
        "OPENAI_COMPAT" -> "OPENAI_CUSTOM"
        "HY-MT3", "HY_MT3", "HYMT3" -> "HY_MT3"
        "TRANSLATE-GEMMA", "TRANSLATEGEMMA", "TRANSLATE_GEMMA" -> "TRANSLATE_GEMMA"
        "QWEN3", "QWEN3_LOCAL", "QWEN_LOCAL" -> "QWEN_LOCAL"
        "" -> "ZHIPU"
        else -> raw.trim().uppercase()
    }
}

/** 统一管理翻译引擎与云端 ASR 引擎的完整信息目录（对齐移动端核心引擎配置）。 */
object EngineCatalog {

    const val OLLAMA_DOWNLOAD_URL = "https://ollama.com/download"

    val API_TRANSLATION_ENGINES: List<TranslationProviderSpec> = listOf(
        TranslationProviderSpec(
            id = "DEEPSEEK",
            name = "DeepSeek",
            shortName = "DeepSeek",
            badgeText = "DS",
            brandColorLong = 0xFF3B82F6,
            categoryBadge = "商业 API · 按量计费",
            developer = "深度求索 (DeepSeek)",
            highlight = "长句理解与重组较好 · 按量计费成本低",
            costDesc = "按使用量计费（千字几厘钱，需充值）",
            suitableScenarios = "主播长句口播、技术讲座、日常弹幕与口语字幕",
            detailText = "DeepSeek 官方 API。在中英日长难句拆解重组上表现极佳，支持开启或关闭 AI 深度思考模式。",
            defaultBaseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-v4-flash",
            recommendedModels = ModelPresets.forEngine("DEEPSEEK"),
            keyUrl = "https://platform.deepseek.com/api_keys",
            keyGuideSteps = listOf(
                "访问 platform.deepseek.com 登录并进入 API Keys 页面",
                "点击「创建 API Key」，复制 sk- 开头的密钥填入上方",
                "日常直播建议关闭「AI 深度思考」，首字延迟可降至 500ms 内",
            ),
            supportsThinkingToggle = true,
            thinkingOffStyle = ThinkingOffStyle.THINKING_OBJECT,
        ),
        TranslationProviderSpec(
            id = "ZHIPU",
            name = "智谱 GLM",
            shortName = "智谱 GLM",
            badgeText = "GLM",
            brandColorLong = 0xFF8B5CF6,
            categoryBadge = "商业 API · 免费额度",
            developer = "智谱 AI (GLM)",
            highlight = "glm-4-flash 提供免费调用额度 · 国内直连",
            costDesc = "glm-4-flash 模型提供免费调用额度",
            suitableScenarios = "零成本日常字幕、口语对话翻译、国内直连免折腾",
            detailText = "智谱大模型接口。glm-4-flash 模型开放免费调用额度，国内直连无需代理，适合录播长时间批量字幕翻译。",
            defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-flash",
            recommendedModels = ModelPresets.forEngine("ZHIPU"),
            keyUrl = "https://bigmodel.cn/usercenter/apikeys",
            keyGuideSteps = listOf(
                "访问 bigmodel.cn 注册登录后进入「API 密钥」",
                "创建并复制密钥填入上方（格式通常为 xxx.yyy）",
                "模型保持默认的 glm-4-flash 即可享受免费额度",
            ),
            supportsThinkingToggle = true,
            thinkingOffStyle = ThinkingOffStyle.THINKING_OBJECT,
        ),
        TranslationProviderSpec(
            id = "GEMINI",
            name = "Gemini",
            shortName = "Gemini",
            badgeText = "GM",
            brandColorLong = 0xFF06B6D4,
            categoryBadge = "商业 API · 谷歌模型",
            developer = "Google",
            highlight = "谷歌多模态大模型 · 多语种覆盖较全",
            costDesc = "Google AI Studio 提供免费调用配额（需可用网络或中转）",
            suitableScenarios = "欧美直播、小语种互译、地道口语润色",
            detailText = "Google Gemini 大模型系列。通过官方 OpenAI 兼容层接入，语感自然；国内网络可配置可用反代地址。",
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-3.8-flash",
            recommendedModels = ModelPresets.forEngine("GEMINI"),
            keyUrl = "https://aistudio.google.com/app/apikey",
            keyGuideSteps = listOf(
                "打开 Google AI Studio (aistudio.google.com) 点击 Create API Key",
                "将生成的 AIza... 密钥填入上方 API Key 栏",
                "如本地直连不通，可将 Base URL 改为你的中转 / 反代 /v1 地址",
            ),
            supportsThinkingToggle = true,
            thinkingOffStyle = ThinkingOffStyle.REASONING_EFFORT,
        ),
        TranslationProviderSpec(
            id = "SILICONFLOW",
            name = "硅基流动",
            shortName = "硅基流动",
            badgeText = "SF",
            brandColorLong = 0xFF6366F1,
            categoryBadge = "商业 API · 托管平台",
            developer = "硅基流动 (SiliconFlow)",
            highlight = "新用户送额度 · 免费调用 Qwen/GLM 开源版",
            costDesc = "部分 7B/9B 模型免费，DeepSeek/Qwen 满血版按量计费",
            suitableScenarios = "国内高速一站调用多家开源模型、单 Key 兼顾语音识别",
            detailText = "国内大模型 API 托管平台，内置 Qwen2.5-7B-Instruct、GLM-4-9B 等免费开源模型；与「硅基流动语音识别」可共用同一把 Key。",
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-7B-Instruct",
            recommendedModels = ModelPresets.forEngine("SILICONFLOW"),
            keyUrl = "https://cloud.siliconflow.cn/account/ak",
            keyGuideSteps = listOf(
                "注册登录 cloud.siliconflow.cn -> API 密钥 -> 新建 API 密钥",
                "同一把 Key 可同时用于「硅基流动」翻译与语音识别 (ASR)",
                "点下方模型名称可切换 Qwen/Qwen2.5-7B-Instruct 等免费高速模型",
            ),
        ),
        TranslationProviderSpec(
            id = "ALIDASHSCOPE",
            name = "阿里云百炼",
            shortName = "阿里云百炼",
            badgeText = "Ali",
            brandColorLong = 0xFFFF6A00,
            categoryBadge = "商业 API · 阿里接口",
            developer = "阿里巴巴 (DashScope)",
            highlight = "通义千问全系列 + 翻译专用模型 · 国内稳定",
            costDesc = "新账号赠百万级免费体验 Token，后续按量计费",
            suitableScenarios = "国内网络直连、专精机器翻译模型 qwen-mt-turbo",
            detailText = "阿里云百炼官方接口。提供通义千问（qwen-plus / qwen-turbo）与翻译专精模型（qwen-mt-turbo），国内直连稳定。",
            defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus",
            recommendedModels = ModelPresets.forEngine("ALIDASHSCOPE"),
            keyUrl = "https://bailian.console.aliyun.com/?apiKey=1#/api-key",
            keyGuideSteps = listOf(
                "登录阿里云百炼控制台 -> 右上角「API-KEY」创建密钥",
                "与「阿里云百炼 FunASR」语音识别可共用同一把 DashScope Key",
            ),
            hasRecommendedDropdown = true,
        ),
        TranslationProviderSpec(
            id = "OPENAI_CUSTOM",
            name = "自定义 OpenAI",
            shortName = "自定义 OpenAI",
            badgeText = "OAI",
            brandColorLong = 0xFFEC4899,
            categoryBadge = "自定义 API · 兼容协议",
            developer = "标准 OpenAI 兼容协议",
            highlight = "支持任意聚合中转、OpenRouter、腾讯混元或本机服务",
            costDesc = "视所配置的服务商计费规则而定",
            suitableScenarios = "OneAPI/NewAPI 聚合站、OpenRouter、本机或私有 GPU 服务",
            detailText = "通用 OpenAI Chat Completions 兼容插槽。自由填写服务地址、Key 与模型名，支持实时拉取 /models 列表。",
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            recommendedModels = ModelPresets.forEngine("OPENAI_CUSTOM"),
            keyUrl = "https://platform.openai.com/api-keys",
            keyGuideSteps = listOf(
                "填写服务商提供的 Base URL（一般以 /v1 结尾）",
                "如本机或局域网无需认证可留空 Key；公网 HTTPS 接口需填入 Bearer Key",
                "点击模型框进入模型选择器，可一键「检查可用性」拉取远端模型",
            ),
        ),
    )

    val OPEN_SOURCE_TRANSLATION_ENGINES: List<OpenSourceTranslationSpec> = listOf(
        OpenSourceTranslationSpec(
            id = "HY_MT3",
            name = "腾讯混元 Hy-MT3 (多语种开源)",
            shortName = "混元 Hy-MT3",
            badgeText = "MT3",
            brandColorLong = 0xFF0052D9,
            categoryBadge = "本机 / 局域网 · 102语种专精",
            developer = "腾讯混元 (Apache 2.0)",
            highlight = "1.8B 纯 CPU 可流畅跑 · 游戏本地化与口语/OCR 纠偏优化",
            costDesc = "开源免费 (Apache 2.0) · Ollama 本机或局域网运行",
            suitableScenarios = "全语种直播双语字幕、游戏/二次元台词本地化、无独显电脑离线翻译",
            detailText = "腾讯混元第三代专用开源翻译模型（1.8B / 7B / 30B-A3B），支持 102 种语言并专项优化游戏本地化与口语纠错。1.8B Q4 峰值内存约 1.6~2GB，支持本机 127.0.0.1 或局域网 Ollama / llama.cpp 部署。",
            mode = OpenSourceMode.OLLAMA_LAN,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "hy-mt3:1.8b",
            ollamaCommand = "ollama run hf.co/tencent/Hy-MT3-1.8B-GGUF:Q4_K_M",
            modelScopeUrl = "https://www.modelscope.cn/models/Tencent-Hunyuan/Hy-MT3-1.8B-GGUF",
            hfMirrorUrl = "https://hf-mirror.com/tencent/Hy-MT3-1.8B-GGUF",
            guideSteps = listOf(
                "推荐方式：解压网盘模型包后双击「一键导入Ollama.bat」，会自动创建本地别名 hy-mt3:1.8b 或 hy-mt3:7b（与默认模型名直接对应，本机监听 http://127.0.0.1:11434/v1）",
                "或直接运行下方 ollama run 命令从远程拉取；此方式注册的模型名为 hf.co/tencent/Hy-MT3-1.8B-GGUF:Q4_K_M，请在上方模型选择器中点选该项（或执行 ollama cp 为 hy-mt3:1.8b）",
                "Key 保持留空即可，连局域网其他电脑时将地址改为对方内网 IP，点击「保存并测试连接」验证生效",
            ),
        ),
        OpenSourceTranslationSpec(
            id = "SEED_X",
            name = "Seed-X-7B (字节开源)",
            shortName = "Seed-X-7B",
            badgeText = "SX",
            brandColorLong = 0xFFF59E0B,
            categoryBadge = "本机 / 局域网 · 翻译微调",
            developer = "字节跳动 (ByteDance Seed)",
            highlight = "专为多语种指令翻译微调 · 7B 轻显存高精",
            costDesc = "开源免费 · Ollama 本机或局域网运行",
            suitableScenarios = "视频字幕打轴、中英口语俚语与成语表达",
            detailText = "字节跳动开源的专业 7B 翻译模型，成语与网络流行语对齐自然，支持本机或局域网 OpenAI 兼容服务调用。",
            mode = OpenSourceMode.OLLAMA_LAN,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "seed-x:7b",
            ollamaCommand = "ollama run hf.co/mradermacher/Seed-X-Instruct-7B-GGUF:Q4_K_M",
            modelScopeUrl = "https://www.modelscope.cn/models/bytedance-community/Seed-X-PPO-7B",
            hfMirrorUrl = "https://hf-mirror.com/mradermacher/Seed-X-Instruct-7B-GGUF",
        ),
        OpenSourceTranslationSpec(
            id = "TRANSLATE_GEMMA",
            name = "Google TranslateGemma (55语种专译)",
            shortName = "TranslateGemma",
            badgeText = "TG",
            brandColorLong = 0xFF0EA5E9,
            categoryBadge = "本机 / 局域网 · 谷歌专用翻译",
            developer = "Google (Gemma 3 翻译微调)",
            highlight = "4B/12B 专精 55 语种互译 · 轻量直出",
            costDesc = "开源免费 · 网盘一键导入或 Ollama 拉取",
            suitableScenarios = "欧美多语种直播、英德法西日韩互译、追求地道口语表达",
            detailText = "Google 基于 Gemma 3 专项微调的开源翻译模型（4B / 12B / 27B），覆盖 55 种主流语言；4B Q4 仅约 2.3GB，可网盘双击导入或 Ollama 一行拉取。",
            mode = OpenSourceMode.OLLAMA_LAN,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "translategemma:4b",
            ollamaCommand = "ollama run translategemma:4b",
            modelScopeUrl = "https://www.modelscope.cn/models/42ailab/TranslateGemma-4B-GGUF",
            hfMirrorUrl = "https://hf-mirror.com/mradermacher/translategemma-4b-it-GGUF",
            guideSteps = listOf(
                "先安装并启动 Ollama（默认监听 http://127.0.0.1:11434/v1）",
                "解压电脑版网盘包双击「一键导入Ollama.bat」，或在终端执行 ollama run translategemma:4b",
                "Key 保持留空即可，点击「保存并测试连接」验证连通性",
            ),
        ),
        OpenSourceTranslationSpec(
            id = "SAKURA",
            name = "SakuraLLM (日漫汉化 · 7B/14B)",
            shortName = "SakuraLLM",
            badgeText = "SK",
            brandColorLong = 0xFFEC4899,
            categoryBadge = "本机 / 局域网 · ACG微调",
            developer = "Sakura 社区 (Qwen 微调)",
            highlight = "专为日语生肉 / VTuber 字幕微调 · 提供 7B/14B 双档",
            costDesc = "开源免费 · 8G 显存选 sakura:7b，12G+ 选 sakura:14b",
            suitableScenarios = "日语直播录播、VTuber 生肉、二次元词汇与称谓保持",
            detailText = "日译中轻小说与二次元字幕微调模型。网盘提供 7B（约 4GB，适合 8G 显存）与 14B（约 7.6GB，适合 12G+ 显存）双版本，双击即可导入 Ollama。",
            mode = OpenSourceMode.OLLAMA_LAN,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "sakura:14b",
            ollamaCommand = "ollama run hf.co/SakuraLLM/Sakura-14B-Qwen3-v1.5-GGUF:IQ4_XS",
            modelScopeUrl = "https://www.modelscope.cn/models/sakuraumi/Sakura-14B-Qwen3-v1.5-GGUF",
            hfMirrorUrl = "https://hf-mirror.com/SakuraLLM/Sakura-14B-Qwen3-v1.5-GGUF",
            guideSteps = listOf(
                "本机启动 Ollama 默认监听 http://127.0.0.1:11434/v1；若连另一台电脑可设置 OLLAMA_HOST=0.0.0.0 并填其内网 IP",
                "解压电脑版网盘包双击「一键导入Ollama.bat」（8G 显存导 7B 后上方模型切 sakura:7b，12G+ 导 14B 用 sakura:14b）",
                "Key 保持留空即可，点击「保存并测试连接」验证连通性",
            ),
        ),
        OpenSourceTranslationSpec(
            id = "QWEN_LOCAL",
            name = "Qwen3-8B (通义千问3开源)",
            shortName = "Qwen3-8B",
            badgeText = "Q3",
            brandColorLong = 0xFF3B82F6,
            categoryBadge = "本机 / 局域网 · 新一代通义",
            developer = "阿里通义千问开源",
            highlight = "新一代通义 8B · 复杂术语表与长句润色能力强",
            costDesc = "开源免费 · 6~8G 显存可跑 · 网盘直导或 Ollama 拉取",
            suitableScenarios = "强术语约束字幕、中英日韩长句润色、家用 3060/4060 显卡批量翻录播",
            detailText = "阿里通义千问 3 代 8B 开源模型，中英日韩理解、上下文润色与严格遵循术语表能力显著强于 Qwen2.5-7B；支持网盘一键导入或 Ollama 直接拉取。",
            mode = OpenSourceMode.OLLAMA_LAN,
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            defaultModel = "qwen3:8b",
            ollamaCommand = "ollama run qwen3:8b",
            modelScopeUrl = "https://www.modelscope.cn/models/Qwen/Qwen3-8B-GGUF",
            hfMirrorUrl = "https://hf-mirror.com/Qwen/Qwen3-8B-GGUF",
            guideSteps = listOf(
                "先安装并启动 Ollama（默认监听 http://127.0.0.1:11434/v1）",
                "解压电脑版网盘包双击「一键导入Ollama.bat」，或在终端执行 ollama run qwen3:8b",
                "Key 保持留空即可，点击「保存并测试连接」验证连通性",
            ),
        ),
        OpenSourceTranslationSpec(
            id = "MICROSOFT",
            name = "微软翻译 (免密通道)",
            shortName = "微软翻译",
            badgeText = "MS",
            brandColorLong = 0xFF06B6D4,
            categoryBadge = "免密直连 · 网页接口",
            developer = "Microsoft Edge API",
            highlight = "无需任何 Key · 国内直连稳定 · 批量极快",
            costDesc = "免费使用 · 零配置",
            suitableScenarios = "开箱即用、不想注册 API Key 的快速双语字幕",
            detailText = "内置微软 Edge 同款免密翻译通道，国内网络直连可用且支持按批快速翻译字幕，无需账号和密钥。",
            mode = OpenSourceMode.KEYLESS_FREE,
        ),
        OpenSourceTranslationSpec(
            id = "GOOGLE_FREE",
            name = "谷歌翻译 (免密通道)",
            shortName = "谷歌翻译",
            badgeText = "GG",
            brandColorLong = 0xFFF59E0B,
            categoryBadge = "免密通道 · 百种语言",
            developer = "Google 网页通道",
            highlight = "无需 Key · 语种覆盖全",
            costDesc = "免费使用 · 需当前网络可访问 Google",
            suitableScenarios = "海外直播或备用翻译通道",
            detailText = "Google GTX 网页翻译免密接口，语种丰富；受网络环境和频次限流影响，直连不通时可切「微软翻译」。",
            mode = OpenSourceMode.KEYLESS_FREE,
        ),
        OpenSourceTranslationSpec(
            id = "NONE",
            name = "仅识别 (不翻译 · 纯离线)",
            shortName = "已跳过",
            badgeText = "OFF",
            brandColorLong = 0xFF64748B,
            categoryBadge = "纯端侧 · 原声字幕",
            developer = "本地 ASR 直通",
            highlight = "跳过翻译大模型 · 直接输出原文 SRT 时间轴",
            costDesc = "完全离线 · 零费用 · 最快完成",
            suitableScenarios = "中文主播录中文单语字幕、会议原声留档",
            detailText = "开启后语音识别结果不送入翻译模型，直接产出原语言字幕文件，适合只需单语原声时间轴的场景。",
            mode = OpenSourceMode.PASSTHROUGH_NONE,
        ),
    )

    val CLOUD_ASR_ENGINES: List<CloudAsrSpec> = listOf(
        CloudAsrSpec(
            engine = AsrEngine.FUNASR_CLOUD,
            name = "阿里云百炼 FunASR",
            shortName = "阿里 FunASR",
            badgeText = "ASR",
            brandColorLong = 0xFF3B82F6,
            categoryBadge = "云端流式 · 阿里接口",
            developer = "阿里巴巴 (DashScope)",
            highlight = "WebSocket 实时识别 · 普通话与方言极准",
            costDesc = "阿里云百炼按量计费（新用户赠送免费额度）",
            suitableScenarios = "高精度中文直播、方言与专业术语转写",
            detailText = "阿里云百炼官方实时语音识别，支持 fun-asr-realtime、paraformer-realtime-v2 等模型；与阿里云百炼翻译共用同一把 Key。",
            defaultEndpoint = "wss://dashscope.aliyuncs.com/api-ws/v1/inference/",
            defaultModel = "fun-asr-realtime",
            presetModels = listOf("fun-asr-realtime", "paraformer-realtime-v2", "qwen-audio-asr-realtime"),
            keyUrl = "https://bailian.console.aliyun.com/?apiKey=1#/api-key",
            guideSteps = listOf(
                "使用阿里云百炼 DashScope API Key（可与翻译页共用）",
                "使用 Qwen-Audio 系列模型时才需填写业务空间 Workspace ID，默认 FunASR/Paraformer 留空即可",
            ),
            supportsWorkspaceId = true,
        ),
        CloudAsrSpec(
            engine = AsrEngine.SILICONFLOW_ASR,
            name = "硅基流动 SenseVoice",
            shortName = "硅基流动 ASR",
            badgeText = "SF",
            brandColorLong = 0xFF6366F1,
            categoryBadge = "云端转写 · 免费模型",
            developer = "硅基流动 (SiliconFlow)",
            highlight = "SenseVoiceSmall 免费托管 · 不占本机本地推理资源",
            costDesc = "FunAudioLLM/SenseVoiceSmall 免费调用",
            suitableScenarios = "后台批量无声转写、低负载长录播识别",
            detailText = "按切句上传 WAV 至硅基流动 /v1/audio/transcriptions，零本地推理开销；同一把硅基流动 Key 可同时用于 ASR 和翻译。",
            defaultEndpoint = "https://api.siliconflow.cn/v1/audio/transcriptions",
            defaultModel = "FunAudioLLM/SenseVoiceSmall",
            presetModels = listOf("FunAudioLLM/SenseVoiceSmall", "TeleAI/TeleSpeechASR"),
            keyUrl = "https://cloud.siliconflow.cn/account/ak",
            guideSteps = listOf(
                "填入硅基流动 API Key（与硅基流动翻译共用）",
                "默认模型 FunAudioLLM/SenseVoiceSmall 免费且响应较快",
            ),
        ),
        CloudAsrSpec(
            engine = AsrEngine.WHISPER_API,
            name = "自定义 OpenAI Whisper",
            shortName = "OpenAI Whisper",
            badgeText = "WSP",
            brandColorLong = 0xFF8B5CF6,
            categoryBadge = "自定义 API · 音频转录",
            developer = "OpenAI Whisper 协议",
            highlight = "兼容 OpenAI / Groq 高速 Whisper / 自建 Faster-Whisper",
            costDesc = "视配置服务商而定（Groq 提供免费配额）",
            suitableScenarios = "99 种外语与欧美直播、本机或局域网 Faster-Whisper 服务",
            detailText = "标准 POST /v1/audio/transcriptions 音频转录接口，切分音频为 16kHz WAV 上传，可配 Groq 或自建 HTTP 服务。",
            defaultEndpoint = "https://api.openai.com/v1/audio/transcriptions",
            defaultModel = "whisper-1",
            presetModels = listOf("whisper-1", "whisper-large-v3-turbo", "whisper-large-v3"),
            keyUrl = "https://console.groq.com/keys",
            guideSteps = listOf(
                "使用 Groq 免费加速：地址填 https://api.groq.com/openai/v1/audio/transcriptions，模型选 whisper-large-v3-turbo",
                "使用本机/局域网 Faster-Whisper 时可直接填 http://127.0.0.1:8000/v1/audio/transcriptions 且 Key 留空",
            ),
        ),
        CloudAsrSpec(
            engine = AsrEngine.VOLCENGINE_ASR,
            name = "火山引擎豆包 ASR",
            shortName = "火山豆包 ASR",
            badgeText = "VOLC",
            brandColorLong = 0xFF0EA5E9,
            categoryBadge = "原有兼容 · 字节大模型",
            developer = "字节跳动火山引擎",
            highlight = "保留火山引擎大模型 ASR 凭据配置槽位",
            costDesc = "按火山引擎语音控制台配额计费",
            suitableScenarios = "已购买火山语音服务资源包的用户",
            detailText = "完整保留火山引擎大模型 ASR 槽位与 AppID / Access Token 连通测试支持。",
            defaultEndpoint = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit",
            defaultModel = "bigmodel",
            presetModels = listOf("bigmodel"),
            keyUrl = "https://console.volcengine.com/speech/app",
            guideSteps = listOf(
                "在火山引擎语音技术控制台获取 AppID 与 Access Token",
                "上方分别填入 Access Token（即 ASR Key）与 AppID",
            ),
            needsAppId = true,
        ),
    )

    fun findApiTranslation(rawId: String): TranslationProviderSpec? {
        val canonical = ModelPresets.canonicalTranslationId(rawId)
        return API_TRANSLATION_ENGINES.firstOrNull { it.id == canonical }
    }

    fun findOpenSourceTranslation(rawId: String): OpenSourceTranslationSpec? {
        val canonical = ModelPresets.canonicalTranslationId(rawId)
        return OPEN_SOURCE_TRANSLATION_ENGINES.firstOrNull { it.id == canonical }
    }

    private val LEGACY_OPEN_SOURCE_TRANSLATION_IDS = setOf("NLLB_200")

    fun isOpenSourceTranslation(rawId: String): Boolean {
        val canonical = ModelPresets.canonicalTranslationId(rawId)
        return findOpenSourceTranslation(canonical) != null || canonical in LEGACY_OPEN_SOURCE_TRANSLATION_IDS
    }

    fun isKeylessTranslation(rawId: String): Boolean = when (ModelPresets.canonicalTranslationId(rawId)) {
        "MICROSOFT", "GOOGLE_FREE", "NONE" -> true
        else -> false
    }

    fun isKeyOptionalTranslation(rawId: String): Boolean = isOpenSourceTranslation(rawId)

    fun translationDisplayName(rawId: String): String {
        val id = ModelPresets.canonicalTranslationId(rawId)
        findApiTranslation(id)?.let { return it.shortName }
        findOpenSourceTranslation(id)?.let { return it.shortName }
        return when (id) {
            "HUNYUAN" -> "腾讯混元 (兼容)"
            "SEED_X" -> "Seed-X-7B (兼容)"
            "QWEN_LOCAL" -> "Qwen2.5-7B (兼容)"
            "NLLB_200" -> "Meta NLLB (兼容)"
            else -> id
        }
    }

    fun translationBrandColor(rawId: String): Long {
        val id = ModelPresets.canonicalTranslationId(rawId)
        findApiTranslation(id)?.let { return it.brandColorLong }
        findOpenSourceTranslation(id)?.let { return it.brandColorLong }
        return 0xFF3B82F6
    }

    fun defaultBaseUrlForTranslation(rawId: String): String {
        val id = ModelPresets.canonicalTranslationId(rawId)
        findApiTranslation(id)?.let { return it.defaultBaseUrl }
        findOpenSourceTranslation(id)?.let { return it.defaultBaseUrl }
        return when (id) {
            "HUNYUAN" -> "https://api.hunyuan.cloud.tencent.com/v1"
            "SEED_X", "QWEN_LOCAL" -> "http://127.0.0.1:11434/v1"
            "NLLB_200" -> "http://127.0.0.1:8000/v1"
            else -> ""
        }
    }

    fun defaultModelForTranslation(rawId: String): String {
        val id = ModelPresets.canonicalTranslationId(rawId)
        findApiTranslation(id)?.let { return it.defaultModel }
        findOpenSourceTranslation(id)?.let { return it.defaultModel }
        return when (id) {
            "HUNYUAN" -> "hunyuan-turbo"
            "SEED_X" -> "seed-x:7b"
            "QWEN_LOCAL" -> "qwen2.5:7b"
            "NLLB_200" -> "nllb-200"
            else -> "gpt-4o-mini"
        }
    }

    fun supportsThinkingToggle(rawId: String): Boolean =
        findApiTranslation(rawId)?.supportsThinkingToggle == true

    fun thinkingOffStyleFor(rawId: String): ThinkingOffStyle =
        findApiTranslation(rawId)?.thinkingOffStyle ?: ThinkingOffStyle.NONE

    fun findCloudAsr(engine: AsrEngine): CloudAsrSpec? =
        CLOUD_ASR_ENGINES.firstOrNull { it.engine == engine }

    fun resolveTranslationSlot(cfg: SubtitleModelConfig, providerId: String): EngineSlotConfig {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        cfg.engineConfigs[canonical]?.let { return it }
        cfg.engineConfigs[providerId.trim().uppercase()]?.let { return it }
        cfg.engineConfigs.entries
            .firstOrNull { ModelPresets.canonicalTranslationId(it.key) == canonical }
            ?.value
            ?.let { return it }
        if (ModelPresets.canonicalTranslationId(cfg.translationProvider) == canonical) {
            return EngineSlotConfig(
                model = cfg.translationModel.ifBlank { defaultModelForTranslation(canonical) },
                baseUrl = cfg.translationBaseUrl.ifBlank { defaultBaseUrlForTranslation(canonical) },
                thinking = cfg.aiDeepThinking,
            )
        }
        return EngineSlotConfig(
            model = defaultModelForTranslation(canonical),
            baseUrl = defaultBaseUrlForTranslation(canonical),
            thinking = false,
        )
    }

    fun applyTranslationSelection(
        cfg: SubtitleModelConfig,
        providerId: String,
        model: String,
        baseUrl: String,
        thinking: Boolean,
        activate: Boolean = true,
    ): SubtitleModelConfig {
        val canonical = ModelPresets.canonicalTranslationId(providerId)
        val cleanModel = model.trim().ifBlank { defaultModelForTranslation(canonical) }
        val cleanUrl = baseUrl.trim().ifBlank { defaultBaseUrlForTranslation(canonical) }
        val updatedMap = cfg.engineConfigs.toMutableMap().apply {
            keys.removeAll { it != canonical && ModelPresets.canonicalTranslationId(it) == canonical }
            this[canonical] = EngineSlotConfig(model = cleanModel, baseUrl = cleanUrl, thinking = thinking)
        }
        return if (activate) {
            cfg.copy(
                enableTranslation = canonical != "NONE",
                translationProvider = canonical,
                translationModel = cleanModel,
                translationBaseUrl = cleanUrl,
                aiDeepThinking = thinking,
                engineConfigs = updatedMap,
            )
        } else {
            cfg.copy(engineConfigs = updatedMap)
        }
    }

    fun resolveAsrSlot(cfg: SubtitleModelConfig, engine: AsrEngine): AsrSlotConfig {
        cfg.asrConfigs[engine.id]?.let { return it }
        val spec = findCloudAsr(engine)
        if (cfg.asrEngine == engine && engine != AsrEngine.SENSEVOICE_LOCAL) {
            return AsrSlotConfig(
                model = cfg.asrModel.ifBlank { spec?.defaultModel.orEmpty() },
                endpoint = cfg.asrEndpoint.ifBlank { spec?.defaultEndpoint.orEmpty() },
                workspaceId = cfg.asrWorkspaceId,
                appId = cfg.asrAppId,
            )
        }
        return AsrSlotConfig(
            model = spec?.defaultModel.orEmpty(),
            endpoint = spec?.defaultEndpoint.orEmpty(),
            workspaceId = "",
            appId = "",
        )
    }

    fun applyCloudAsrSelection(
        cfg: SubtitleModelConfig,
        engine: AsrEngine,
        model: String,
        endpoint: String,
        workspaceId: String,
        appId: String,
    ): SubtitleModelConfig {
        val spec = findCloudAsr(engine)
        val cleanModel = model.trim().ifBlank { spec?.defaultModel.orEmpty() }
        val cleanEndpoint = endpoint.trim().ifBlank { spec?.defaultEndpoint.orEmpty() }
        val cleanWorkspace = workspaceId.trim()
        val cleanAppId = appId.trim()
        val updatedMap = cfg.asrConfigs.toMutableMap().apply {
            this[engine.id] = AsrSlotConfig(
                model = cleanModel,
                endpoint = cleanEndpoint,
                workspaceId = cleanWorkspace,
                appId = cleanAppId,
            )
        }
        return cfg.copy(
            asrEngine = engine,
            asrModel = cleanModel,
            asrEndpoint = cleanEndpoint,
            asrWorkspaceId = cleanWorkspace,
            asrAppId = cleanAppId,
            asrConfigs = updatedMap,
        )
    }

    data class EffectiveCloudAsrConfig(
        val engine: AsrEngine,
        val spec: CloudAsrSpec?,
        val endpoint: String,
        val model: String,
        val workspaceId: String,
        val appId: String,
    )

    /** 统一解析当前生效的云端 ASR 引擎、地址与模型，确保预检与实际上传共用同一配置快照。 */
    fun resolveEffectiveCloudAsr(config: com.liverec.desktop.data.MonitorConfig): EffectiveCloudAsrConfig {
        val modelCfg = config.subtitleModel
        val explicitEngine = modelCfg.asrEngine
        val effectiveEngine = if (explicitEngine != AsrEngine.SENSEVOICE_LOCAL) explicitEngine else AsrEngine.WHISPER_API
        val slot = resolveAsrSlot(modelCfg, effectiveEngine)
        val spec = findCloudAsr(effectiveEngine)
        val endpoint = if (explicitEngine != AsrEngine.SENSEVOICE_LOCAL) {
            slot.endpoint.trim().ifBlank { modelCfg.asrEndpoint.trim().ifBlank { spec?.defaultEndpoint.orEmpty() } }
        } else {
            config.subtitleAsrApiUrl.trim().ifBlank { slot.endpoint.trim().ifBlank { spec?.defaultEndpoint.orEmpty() } }
        }
        val model = if (explicitEngine != AsrEngine.SENSEVOICE_LOCAL) {
            slot.model.trim().ifBlank { modelCfg.asrModel.trim().ifBlank { spec?.defaultModel.orEmpty() } }
        } else {
            config.subtitleAsrModel.trim().ifBlank { slot.model.trim().ifBlank { spec?.defaultModel.orEmpty() } }
        }
        return EffectiveCloudAsrConfig(
            engine = effectiveEngine,
            spec = spec,
            endpoint = endpoint,
            model = model,
            workspaceId = slot.workspaceId.trim().ifBlank { modelCfg.asrWorkspaceId.trim() },
            appId = slot.appId.trim().ifBlank { modelCfg.asrAppId.trim() },
        )
    }
}

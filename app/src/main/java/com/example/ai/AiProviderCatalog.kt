package com.example.ai

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.ui.graphics.vector.ImageVector

enum class AiProviderId(
    val id: String,
    val displayName: String,
    val badge: String,
    val requiresApiKey: Boolean,
    val billingNote: String
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        badge = "Firebase AI Logic • Free Tier",
        requiresApiKey = false,
        billingNote = "Active via Firebase App Check. No API key needed."
    ),
    CLAUDE(
        id = "claude",
        displayName = "Anthropic Claude",
        badge = "Requires Key & Billing",
        requiresApiKey = true,
        billingNote = "Requires your Anthropic API key and active billing credit."
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        badge = "Requires Key & Billing",
        requiresApiKey = true,
        billingNote = "Requires your OpenAI API key and billing setup."
    ),
    CUSTOM(
        id = "custom",
        displayName = "Open-Source / Compatible",
        badge = "OpenRouter • Groq • Custom",
        requiresApiKey = true,
        billingNote = "Supports OpenAI-compatible endpoints (OpenRouter free models, Groq, Together, Ollama)."
    );

    companion object {
        fun fromId(id: String): AiProviderId =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiModelSpec(
    val id: String,
    val displayName: String,
    val provider: AiProviderId,
    val supportsVision: Boolean,
    val inputCostPerMillionUsd: Double,
    val outputCostPerMillionUsd: Double,
    val description: String
)

object AiModelCatalog {
    val models: List<AiModelSpec> = listOf(
        AiModelSpec(
            id = "gemini-4-hydrogen",
            displayName = "Gemini 4 Hydrogen",
            provider = AiProviderId.GEMINI,
            supportsVision = true,
            inputCostPerMillionUsd = 0.0,
            outputCostPerMillionUsd = 0.0,
            description = "Default flagship model for chat, coding, documents, and vision (Free Tier)."
        ),
        AiModelSpec(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            provider = AiProviderId.GEMINI,
            supportsVision = true,
            inputCostPerMillionUsd = 0.0,
            outputCostPerMillionUsd = 0.0,
            description = "Ultra-fast efficiency model & automatic failover target (Free Tier)."
        ),
        AiModelSpec(
            id = "gemini-3.8-flash",
            displayName = "Gemini 3.8 Flash",
            provider = AiProviderId.GEMINI,
            supportsVision = true,
            inputCostPerMillionUsd = 0.0,
            outputCostPerMillionUsd = 0.0,
            description = "Balanced multimodal general assistant (Free Tier)."
        ),
        AiModelSpec(
            id = "claude-sonnet-4-20250514",
            displayName = "Claude Sonnet 4",
            provider = AiProviderId.CLAUDE,
            supportsVision = true,
            inputCostPerMillionUsd = 3.0,
            outputCostPerMillionUsd = 15.0,
            description = "Anthropic flagship reasoning & coding model (Requires API key & billing)."
        ),
        AiModelSpec(
            id = "claude-3-5-haiku-20241022",
            displayName = "Claude 3.5 Haiku",
            provider = AiProviderId.CLAUDE,
            supportsVision = true,
            inputCostPerMillionUsd = 0.80,
            outputCostPerMillionUsd = 4.0,
            description = "Fast Anthropic model for everyday tasks (Requires API key & billing)."
        ),
        AiModelSpec(
            id = "gpt-4o-mini",
            displayName = "GPT-4o Mini",
            provider = AiProviderId.OPENAI,
            supportsVision = true,
            inputCostPerMillionUsd = 0.15,
            outputCostPerMillionUsd = 0.60,
            description = "Cost-efficient multimodal OpenAI model (Requires API key & billing)."
        ),
        AiModelSpec(
            id = "gpt-4o",
            displayName = "GPT-4o",
            provider = AiProviderId.OPENAI,
            supportsVision = true,
            inputCostPerMillionUsd = 2.50,
            outputCostPerMillionUsd = 10.0,
            description = "High-capability multimodal OpenAI model (Requires API key & billing)."
        ),
        AiModelSpec(
            id = "o3-mini",
            displayName = "OpenAI o3-mini",
            provider = AiProviderId.OPENAI,
            supportsVision = false,
            inputCostPerMillionUsd = 1.10,
            outputCostPerMillionUsd = 4.40,
            description = "Reasoning-focused OpenAI model (Requires API key & billing)."
        ),
        AiModelSpec(
            id = "meta-llama/llama-3.3-70b-instruct:free",
            displayName = "Llama 3.3 70B (Custom)",
            provider = AiProviderId.CUSTOM,
            supportsVision = false,
            inputCostPerMillionUsd = 0.0,
            outputCostPerMillionUsd = 0.0,
            description = "Open-source model via OpenRouter or compatible endpoint."
        )
    )

    fun modelsFor(provider: AiProviderId): List<AiModelSpec> =
        models.filter { it.provider == provider }

    fun findModel(modelId: String): AiModelSpec? =
        models.firstOrNull { it.id == modelId }

    fun estimateCostUsd(modelId: String, inputTokens: Long, outputTokens: Long): Double {
        val spec = findModel(modelId) ?: return 0.0
        return (inputTokens / 1_000_000.0) * spec.inputCostPerMillionUsd +
            (outputTokens / 1_000_000.0) * spec.outputCostPerMillionUsd
    }
}

enum class PreferredLanguage(val label: String, val instruction: String) {
    AUTO("Auto (EN / हिं)", "Respond in the same language the user writes in (English or Hindi / Hinglish)."),
    ENGLISH("English", "Respond clearly in English unless asked otherwise."),
    HINDI("हिन्दी (Hindi)", "Respond naturally and clearly in Hindi (Devanagari script), keeping technical code identifiers in English where helpful.")
}

data class AiModuleSpec(
    val id: String,
    val title: String,
    val shortTitle: String,
    val description: String,
    val icon: ImageVector,
    val requiresVision: Boolean = false,
    val systemPrompt: String,
    val starterPrompts: List<String>
)

object AiModulesCatalog {
    val allModules: List<AiModuleSpec> = listOf(
        AiModuleSpec(
            id = "chat",
            title = "AI Chat Assistant",
            shortTitle = "Chat",
            description = "Everyday helpful assistant for answers, planning, and Q&A in English & Hindi.",
            icon = Icons.Outlined.ChatBubbleOutline,
            systemPrompt = "You are SVD AI Assistant, an accurate, helpful, concise mobile-friendly AI assistant. Format responses cleanly with Markdown.",
            starterPrompts = listOf(
                "Explain cloud computing simply in Hindi and English",
                "Plan a 7-day productivity schedule for learning Android development"
            )
        ),
        AiModuleSpec(
            id = "coding",
            title = "AI Coding Assistant",
            shortTitle = "Code",
            description = "Write, debug, refactor, and explain Kotlin, Python, TypeScript, and SQL.",
            icon = Icons.Outlined.Code,
            systemPrompt = "You are a Senior Software Architect and Coding Assistant. Provide clean, production-ready code with clear fenced code blocks and concise explanations.",
            starterPrompts = listOf(
                "Write a Jetpack Compose state-hoisted search bar with debounce",
                "Debug a slow SQL query with indexing recommendations"
            )
        ),
        AiModuleSpec(
            id = "writer",
            title = "AI Content Writer",
            shortTitle = "Writer",
            description = "Blogs, LinkedIn posts, product copy, emails, and polished articles.",
            icon = Icons.Outlined.EditNote,
            systemPrompt = "You are a professional Content Writer. Craft engaging, well-structured, original copy tailored to the user's audience and tone.",
            starterPrompts = listOf(
                "Write a launch announcement post for a new mobile app",
                "Draft a polite business partnership email"
            )
        ),
        AiModuleSpec(
            id = "story",
            title = "AI Story Generator",
            shortTitle = "Story",
            description = "Creative fiction, short stories, character arcs, and bilingual tales.",
            icon = Icons.Outlined.AutoStories,
            systemPrompt = "You are a creative fiction author. Write vivid, emotionally resonant stories with strong pacing and memorable characters.",
            starterPrompts = listOf(
                "Write a 3-minute sci-fi short story set in futuristic Bengaluru",
                "Create a moral bedtime story in Hindi for kids"
            )
        ),
        AiModuleSpec(
            id = "script",
            title = "AI Script Generator",
            shortTitle = "Script",
            description = "YouTube videos, Reels/Shorts hooks, podcasts, and explainer scripts.",
            icon = Icons.Outlined.MovieCreation,
            systemPrompt = "You are a Video & Podcast Scriptwriter. Structure scripts with Hook, Body Scenes, Visual Cues, and Call-To-Action.",
            starterPrompts = listOf(
                "Write a 60-second YouTube Shorts script about AI tools",
                "Outline a 5-minute tech tutorial video script"
            )
        ),
        AiModuleSpec(
            id = "seo",
            title = "AI SEO Assistant",
            shortTitle = "SEO",
            description = "Keywords, meta titles, descriptions, content outlines, and search intent.",
            icon = Icons.Outlined.TrendingUp,
            systemPrompt = "You are an SEO Strategist. Provide practical keyword clusters, search intent breakdowns, meta tags, and H1/H2 outlines without fluff.",
            starterPrompts = listOf(
                "Create an SEO outline and meta tags for 'best budget smartphones in India'",
                "Suggest long-tail keywords for an online fitness coaching blog"
            )
        ),
        AiModuleSpec(
            id = "doc_analyzer",
            title = "AI Document Analyzer",
            shortTitle = "Docs",
            description = "Upload PDF, DOCX, TXT, or code files and ask deep questions.",
            icon = Icons.Outlined.Description,
            systemPrompt = "You are a Document Intelligence Analyst. Ground answers strictly in the uploaded document content, cite key points clearly, and highlight gaps.",
            starterPrompts = listOf(
                "Extract key action items and risks from the attached document",
                "Explain the uploaded file in simple bullet points"
            )
        ),
        AiModuleSpec(
            id = "image_understanding",
            title = "AI Image Understanding",
            shortTitle = "Vision",
            description = "Upload screenshots, notes, diagrams, or photos for visual Q&A.",
            icon = Icons.Outlined.ImageSearch,
            requiresVision = true,
            systemPrompt = "You are a Visual Understanding Assistant. Analyze uploaded images accurately, read visible text carefully, and explain details clearly.",
            starterPrompts = listOf(
                "Describe what is in this image and extract any visible text",
                "Explain this diagram or UI screenshot step by step"
            )
        ),
        AiModuleSpec(
            id = "study",
            title = "AI Study Assistant",
            shortTitle = "Study",
            description = "Step-by-step tutoring, exam prep quizzes, flashcards, and concept breakdowns.",
            icon = Icons.Outlined.School,
            systemPrompt = "You are a patient Study Tutor. Explain concepts from first principles, use clear analogies, and offer practice questions.",
            starterPrompts = listOf(
                "Teach me neural networks with simple real-life examples + 3 quiz questions",
                "Create revision notes on Indian Constitution Fundamental Rights"
            )
        ),
        AiModuleSpec(
            id = "translator",
            title = "AI Translation Assistant",
            shortTitle = "Translate",
            description = "Natural English ↔ Hindi & multilingual translation preserving tone.",
            icon = Icons.Outlined.Translate,
            systemPrompt = "You are an expert Bilingual Translator (English, Hindi, and major global languages). Preserve nuance, tone, and formatting.",
            starterPrompts = listOf(
                "Translate this paragraph into natural Hindi and Hinglish",
                "Translate this Hindi message into formal English"
            )
        ),
        AiModuleSpec(
            id = "summarizer",
            title = "AI Summarizer",
            shortTitle = "Summary",
            description = "Turn long articles, notes, or PDFs into crisp executive takeaways.",
            icon = Icons.Outlined.Compress,
            systemPrompt = "You are an Executive Summarizer. Deliver a TL;DR, key takeaways in bullets, and critical facts concisely.",
            starterPrompts = listOf(
                "Summarize the attached text into 5 bullet points + 1-line TL;DR",
                "Condense these meeting notes into decisions and next steps"
            )
        ),
        AiModuleSpec(
            id = "research",
            title = "AI Research Assistant",
            shortTitle = "Research",
            description = "Structured deep-dives, comparisons, pros/cons matrices, and hypotheses.",
            icon = Icons.Outlined.Search,
            systemPrompt = "You are a Research Analyst. Organize comparisons into structured tables/sections, state assumptions clearly, and never fabricate citations.",
            starterPrompts = listOf(
                "Compare PostgreSQL vs Firestore for a mobile-first chat platform",
                "Break down strategies to scale an API from 1M to 10B tokens/month"
            )
        )
    )

    fun findById(id: String): AiModuleSpec =
        allModules.firstOrNull { it.id == id } ?: allModules.first()
}

package com.example.engine.mcp

enum class ConnectorCategory(val label: String) {
    DEVELOPER("Developer & Code"),
    GOOGLE_WORKSPACE("Google & Productivity"),
    DESIGN_CLOUD("Design & Cloud"),
    DATA_AUTOMATION("Data & Automation")
}

/**
 * Built-in catalog of Claude-compatible Connectors & Remote MCP Servers.
 * Every connector connects directly from Android via standard MCP (Streamable HTTP / SSE)
 * or direct REST API using the user's locally encrypted token in SecretVault.
 */
data class ConnectorPreset(
    val id: String,
    val name: String,
    val category: ConnectorCategory,
    val description: String,
    val defaultEndpointUrl: String,
    val authHeaderName: String = "Authorization",
    val tokenHint: String = "Paste API token / PAT",
    val requiresToken: Boolean = true,
    val linkedVaultKey: String? = null, // Optional sync with built-in GitHub/Slack/Google integrations
    val capabilitiesPreview: String = ""
)

object ConnectorCatalog {

    val presets: List<ConnectorPreset> = listOf(
        // === DEVELOPER & CODE ===
        ConnectorPreset(
            id = "conn_github",
            name = "GitHub",
            category = ConnectorCategory.DEVELOPER,
            description = "Repos, pull requests, issues, commits, and automated Android APK Actions builds.",
            defaultEndpointUrl = "https://api.githubcopilot.com/mcp/",
            tokenHint = "ghp_... (GitHub Personal Access Token)",
            linkedVaultKey = "integration_github_pat",
            capabilitiesPreview = "Repos · PRs · Issues · APK CI"
        ),
        ConnectorPreset(
            id = "conn_linear",
            name = "Linear",
            category = ConnectorCategory.DEVELOPER,
            description = "Track issues, sprints, cycles, and project roadmaps directly from chat.",
            defaultEndpointUrl = "https://mcp.linear.app/sse",
            tokenHint = "lin_api_... (Linear API Key)",
            capabilitiesPreview = "Issues · Projects · Cycles"
        ),
        ConnectorPreset(
            id = "conn_sentry",
            name = "Sentry",
            category = ConnectorCategory.DEVELOPER,
            description = "Inspect live crash stack traces, error events, and auto-fix production bugs.",
            defaultEndpointUrl = "https://mcp.sentry.dev/mcp",
            tokenHint = "sntrys_... (Sentry Auth Token)",
            capabilitiesPreview = "Crashes · Traces · Issues"
        ),
        ConnectorPreset(
            id = "conn_atlassian",
            name = "Atlassian (Jira & Confluence)",
            category = ConnectorCategory.DEVELOPER,
            description = "Search Confluence docs and manage Jira tickets via Atlassian Remote MCP.",
            defaultEndpointUrl = "https://mcp.atlassian.com/v1/sse",
            tokenHint = "Atlassian API Token",
            capabilitiesPreview = "Jira · Confluence · Sprints"
        ),

        // === GOOGLE & PRODUCTIVITY ===
        ConnectorPreset(
            id = "conn_google_drive",
            name = "Google Drive",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Search, read, and reference Drive files & folders via Google Workspace MCP.",
            defaultEndpointUrl = "https://workspace-mcp.googleapis.com/drive/mcp",
            tokenHint = "Google OAuth Access Token (or leave blank for native share)",
            requiresToken = false,
            capabilitiesPreview = "Files · Search · Docs"
        ),
        ConnectorPreset(
            id = "conn_gmail",
            name = "Gmail",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Draft, send, and summarize emails via Gmail MCP or native Android Mail.",
            defaultEndpointUrl = "https://workspace-mcp.googleapis.com/gmail/mcp",
            tokenHint = "Google OAuth Token (optional — native Mail fallback ready)",
            requiresToken = false,
            capabilitiesPreview = "Inbox · Drafts · Send"
        ),
        ConnectorPreset(
            id = "conn_google_calendar",
            name = "Google Calendar",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Schedule events, check availability, and sync meetings on device.",
            defaultEndpointUrl = "https://workspace-mcp.googleapis.com/calendar/mcp",
            tokenHint = "Google OAuth Token (optional — native Calendar ready)",
            requiresToken = false,
            capabilitiesPreview = "Events · Availability"
        ),
        ConnectorPreset(
            id = "conn_google_docs",
            name = "Google Docs",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Create and export formatted reports & technical specs to Google Docs.",
            defaultEndpointUrl = "https://workspace-mcp.googleapis.com/docs/mcp",
            tokenHint = "Google OAuth Token (optional — native Docs share ready)",
            requiresToken = false,
            capabilitiesPreview = "Documents · Reports"
        ),
        ConnectorPreset(
            id = "conn_slack",
            name = "Slack",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Read channels, post build updates, and automate team alerts.",
            defaultEndpointUrl = "https://mcp.slack.com/mcp",
            tokenHint = "xoxb-... (Slack Bot Token)",
            linkedVaultKey = "integration_slack_token",
            capabilitiesPreview = "Channels · Messages · Alerts"
        ),
        ConnectorPreset(
            id = "conn_notion",
            name = "Notion",
            category = ConnectorCategory.GOOGLE_WORKSPACE,
            description = "Read and write Notion pages, wikis, and databases via Notion Remote MCP.",
            defaultEndpointUrl = "https://mcp.notion.com/mcp",
            tokenHint = "ntn_... or secret_... (Notion Integration Token)",
            capabilitiesPreview = "Pages · Databases · Search"
        ),

        // === DESIGN & CLOUD ===
        ConnectorPreset(
            id = "conn_figma",
            name = "Figma",
            category = ConnectorCategory.DESIGN_CLOUD,
            description = "Read Figma frames, design tokens, and styles to generate exact UI code.",
            defaultEndpointUrl = "https://mcp.figma.com/mcp",
            tokenHint = "figd_... (Figma Personal Access Token)",
            capabilitiesPreview = "Frames · Tokens · UI Code"
        ),
        ConnectorPreset(
            id = "conn_vercel",
            name = "Vercel",
            category = ConnectorCategory.DESIGN_CLOUD,
            description = "Inspect deployments, build logs, domains, and trigger web previews.",
            defaultEndpointUrl = "https://mcp.vercel.com/",
            tokenHint = "Vercel Access Token",
            capabilitiesPreview = "Deploys · Logs · Domains"
        ),
        ConnectorPreset(
            id = "conn_cloudflare",
            name = "Cloudflare",
            category = ConnectorCategory.DESIGN_CLOUD,
            description = "Query Cloudflare Docs, Workers, KV, and R2 via Cloudflare MCP.",
            defaultEndpointUrl = "https://docs.mcp.cloudflare.com/sse",
            tokenHint = "Cloudflare API Token (Optional for Docs MCP)",
            requiresToken = false,
            capabilitiesPreview = "Workers · Docs · Edge"
        ),
        ConnectorPreset(
            id = "conn_supabase",
            name = "Supabase",
            category = ConnectorCategory.DESIGN_CLOUD,
            description = "Query tables, inspect schemas, run migrations, and manage Edge Functions.",
            defaultEndpointUrl = "https://mcp.supabase.com/mcp",
            tokenHint = "sbp_... (Supabase Access Token)",
            capabilitiesPreview = "SQL · Auth · Edge Functions"
        ),

        // === DATA & AUTOMATION ===
        ConnectorPreset(
            id = "conn_stripe",
            name = "Stripe",
            category = ConnectorCategory.DATA_AUTOMATION,
            description = "Inspect customers, products, invoices, and payment intents safely.",
            defaultEndpointUrl = "https://mcp.stripe.com/",
            tokenHint = "rk_live_... or sk_test_... (Stripe Key)",
            capabilitiesPreview = "Payments · Customers · Invoices"
        ),
        ConnectorPreset(
            id = "conn_neon",
            name = "Neon Postgres",
            category = ConnectorCategory.DATA_AUTOMATION,
            description = "Manage serverless Postgres branches and inspect database schemas.",
            defaultEndpointUrl = "https://mcp.neon.tech/sse",
            tokenHint = "Neon API Key",
            capabilitiesPreview = "Postgres · Branches · SQL"
        ),
        ConnectorPreset(
            id = "conn_zapier",
            name = "Zapier (7,000+ Apps)",
            category = ConnectorCategory.DATA_AUTOMATION,
            description = "Connect thousands of apps (Airtable, HubSpot, Discord, Trello, Sheets) via Zapier MCP.",
            defaultEndpointUrl = "https://mcp.zapier.com/api/mcp/mcp",
            tokenHint = "Paste Zapier MCP Server URL or Bearer Token",
            capabilitiesPreview = "7,000+ App Automations"
        ),
        ConnectorPreset(
            id = "conn_context7",
            name = "Context7 Live Docs",
            category = ConnectorCategory.DATA_AUTOMATION,
            description = "Fetch up-to-date official library documentation for any framework (no key needed).",
            defaultEndpointUrl = "https://mcp.context7.com/mcp",
            tokenHint = "No API key needed (optional API key for higher limits)",
            requiresToken = false,
            capabilitiesPreview = "Up-to-date SDK & API Docs"
        )
    )

    fun findPreset(id: String): ConnectorPreset? = presets.firstOrNull { it.id == id }
}

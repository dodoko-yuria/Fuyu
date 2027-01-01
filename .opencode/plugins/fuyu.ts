import { Plugin } from "@opencode/plugin"
import { execFile } from "node:child_process"
import { promisify } from "node:util"

const execFileAsync = promisify(execFile)
const REPO = "dodoko-yuria/Fuyu"

type Run = {
  databaseId: number
  name?: string
  workflowName?: string
  displayTitle?: string
  headBranch?: string
  status: string
  conclusion: string | null
  createdAt: string
  url: string
}

async function gh(args: string[]): Promise<string> {
  const { stdout } = await execFileAsync("gh", args, {
    timeout: 25_000,
    maxBuffer: 1024 * 1024,
  })
  return stdout
}

export default Plugin.define({
  id: "fuyu",
  async setup(ctx) {
    await ctx.tool.transform((editor) => {
      editor.namespace({
        name: "fuyu",
        description: "Read-only helpers for the dodoko-yuria/Fuyu repository",
      })
      editor.add({
        name: "ci_status",
        description:
          "Show recent GitHub Actions runs for dodoko-yuria/Fuyu (read-only, uses gh CLI). Optionally filter by branch.",
        input: {
          type: "object",
          properties: {
            limit: {
              type: "number",
              description: "Number of runs to show (1-20, default 5)",
            },
            branch: {
              type: "string",
              description: "Optional branch name filter",
            },
          },
          additionalProperties: false,
        },
        options: { namespace: "fuyu", codemode: true },
        execute: async (input) => {
          const { limit = 5, branch } = (input ?? {}) as { limit?: number; branch?: string }
          const count = Math.min(Math.max(Math.trunc(Number(limit) || 5), 1), 20)
          const args = [
            "run",
            "list",
            "-R",
            REPO,
            "--limit",
            String(count),
            "--json",
            "databaseId,name,workflowName,displayTitle,headBranch,status,conclusion,createdAt,url",
          ]
          if (branch) args.push("--branch", branch)
          try {
            const raw = await gh(args)
            const runs = JSON.parse(raw) as Run[]
            if (!runs.length) return { content: `No GitHub Actions runs found for ${REPO}.` }
            const lines = runs.map((r) => {
              const state = r.conclusion ? `${r.status}/${r.conclusion}` : r.status
              const workflow = r.workflowName ?? r.name ?? "workflow"
              return `- ${workflow}: ${state} — ${r.displayTitle ?? ""} [${r.headBranch ?? "?"}] ${r.createdAt}\n  ${r.url}`
            })
            return {
              content: `Recent GitHub Actions runs for ${REPO}:\n${lines.join("\n")}`,
            }
          } catch (error) {
            const message = error instanceof Error ? error.message : String(error)
            return { content: `Failed to query GitHub Actions for ${REPO}: ${message}`, isError: true }
          }
        },
      })
    })
  },
})

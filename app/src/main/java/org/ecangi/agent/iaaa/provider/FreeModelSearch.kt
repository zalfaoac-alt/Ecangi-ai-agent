package org.ecangi.agent.iaaa.provider

import android.content.Context

/** Finds him a free model that really works, so he never has to know which name to type. */
internal object FreeModelSearch {
    private const val MAX_TRIES = 6

    /** Tests [drafts] in order and stops at the first that passes, or at a failure that no other model can change. */
    suspend fun firstThatPasses(context: Context, drafts: List<FreeProviderProfile>,
                                onTry: (FreeProviderProfile) -> Unit): FreeProviderRuntime.Examination {
        var last = FreeProviderRuntime.Examination(ModelExam.Result.NO_ROUTE)
        drafts.take(MAX_TRIES).firstOrNull { draft ->
            onTry(draft)
            last = FreeProviderRuntime.examine(context, draft)
            last.result in setOf(ModelExam.Result.PASSED, ModelExam.Result.BAD_KEY, ModelExam.Result.LIMIT,
                ModelExam.Result.BUDGET, ModelExam.Result.UNREACHABLE)
        }
        return last
    }
}

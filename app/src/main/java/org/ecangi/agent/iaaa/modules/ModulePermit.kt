package org.ecangi.agent.iaaa.modules

/**
 * Background work of one module, from its beginning. It ends when the owner switches the module off, also if he
 * switches it on again a moment later. Asking takes no lock, so it may be asked while a store is being written.
 */
internal class ModulePermit private constructor(private val registry: ModuleRegistry, private val id: String,
                                                private val operation: ModuleRegistry.OperationGeneration) {
    /** The module was not switched off since. */
    fun switchedOn(): Boolean = registry.sameModuleGeneration(id, operation)

    /** Nor did he press Stop since. */
    fun holds(): Boolean = registry.stillCurrent(id, operation)

    companion object {
        /** Null while the module is off. */
        fun take(registry: ModuleRegistry, id: String): ModulePermit? =
            registry.operationGeneration(id)?.let { ModulePermit(registry, id, it) }
    }
}

package adapter

/** Describes instructions for a learner. No executable callbacks or model-supplied code. */
enum class ArgumentKind { TEXT, FLAG, NUMBER, SUBJECT_ID }

data class ActionDescriptor(
    val id: String,
    val arguments: Map<String, ArgumentKind>,
    val prerequisites: Set<String>,
    val outcomePredicates: Set<String>,
    val requiredEvidence: Set<AdapterCapability>,
    val instructionTemplate: String
) {
    init {
        require(id.isNotBlank() && instructionTemplate.isNotBlank())
        require((arguments.keys + prerequisites + outcomePredicates).none { it.isBlank() })
    }

    fun canVerify(predicate: String, available: Set<AdapterCapability>): Boolean =
        predicate in outcomePredicates && requiredEvidence.isNotEmpty() && available.containsAll(requiredEvidence)
}

class ActionCatalog(descriptors: Collection<ActionDescriptor>) {
    private val actions = descriptors.associateBy { it.id }
    init { require(actions.size == descriptors.size) { "Duplicate action ID" } }
    operator fun get(id: String): ActionDescriptor? = actions[id]
    val ids: Set<String> get() = actions.keys.toSet()
}

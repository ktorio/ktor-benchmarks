package samples

import kotlinx.serialization.Serializable

// Keep payloads outside benchmarks: AllocationTracker excludes benchmark infrastructure objects.
@Serializable
data class JsonMessage(val message: String, val sequence: Int)

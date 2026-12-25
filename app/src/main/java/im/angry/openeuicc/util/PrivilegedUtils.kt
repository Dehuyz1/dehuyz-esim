package im.angry.openeuicc.util

interface PrivilegedEuiccContextMarker : OpenEuiccContextMarker {
    override val preferenceRepository: PrivilegedPreferenceRepository
        get() = appContainer.preferenceRepository as PrivilegedPreferenceRepository
}

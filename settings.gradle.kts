pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Cukurikik-Extension"

include(":core")
include(":lib")
include(":media-runtime")
include(":src:id:rebahinlk21")
include(":src:id:muvipro")
include(":src:id:kebioskop")
include(":src:id:drakor")
include(":src:en:yomi")
include(":src:id:nontonanimeid")
include(":src:en:nineanime")
include(":src:en:aniwatch")
include(":extension-api")
include(":extensions:manga:xcomic")
include(":extensions:anime:nontonanimeid-my")
include(":extensions:movie:kitanonton")
include(":extensions:anime:donghuanation")
include(":extensions:anime:anichi")
include(":extensions:anime:arnime")
include(":extensions:anime:anidream")
include(":extensions:anime:wibustream")
include(":extensions:anime:anoboytv")
include(":extensions:anime:tutturunime")
include(":extensions:anime:hayanime")
include(":extensions:anime:aniwave")
include(":extensions:anime:animesalt")
include(":extensions:anime:gogoanimes")
include(":extensions:anime:aniwaveby")
include(":extensions:anime:miruroro")
include(":extensions:anime:animepahehk")
include(":extensions:anime:aniwatchtvby")
include(":extensions:anime:aniworldto")
include(":extensions:anime:anichanto")
include(":extensions:anime:animedubhindi")
include(":extensions:anime:kaaal")
include(":extensions:anime:aniwatchws")
include(":extensions:anime:animetsusite")
include(":extensions:anime:anime4i")
include(":extensions:anime:luciferdonghuain")
include(":extensions:anime:chineseanimein")
include(":extensions:anime:anichinro")
include(":extensions:anime:xianxiawn")
include(":extensions:anime:lianqiflix")
include(":extensions:anime:donghuafun")
include(":extensions:anime:rajadonghua")

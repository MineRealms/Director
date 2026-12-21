// KubeJS client_scripts/director/workshop.js
// Sample layout: an aisle at y=64, machine at (8,64,8), lever at (11,64,8).
// Adjust coordinates to your own loaded scene, then /director reload.
const shift = Director.scene("workshop")
const operator = shift.player("operator", "Steve", 4.5, 64, 11.5)
operator.slot(0, "minecraft:iron_pickaxe", 1)
    .slot(1, "minecraft:golden_pickaxe", 1)
    .select(0).switchAt(16, 1)
    .offhand("minecraft:torch")
    .equip("head", "minecraft:iron_helmet")
    .walkNear(8, 64, 8, 3.5)
    .lookAt(8.5, 64.5, 8.5).waitTicks(12)
    .sneak(true).rightClick(8, 64, 8).waitTicks(12).sneak(false)
    .walkTo(11.5, 64, 10.5, 3.5)
    .rightClick(11, 64, 8).waitTicks(12)
    .face("observer").swingOffhand()
shift.player("observer", "Alex", 12.5, 64, 11.5)
    .hold("minecraft:book").face("operator").at(50).face("operator")
    .at(85).swing().at(110).face("operator")

# DiamondLavaLure

Plugin Paper 26.x : les villageois se fichent des diamants au sol, mais dès qu'un
diamant tombe dans la lave, ils courent vers lui en sautant.

## Compiler
Pousse ce dépôt sur GitHub : l'onglet **Actions** compile le plugin.
Télécharge le jar dans les *Artifacts* du run (`DiamondLavaLure`).
Mets-le dans le dossier `plugins/` de ton serveur Paper.

En local : `gradle build` (JDK 25) → `build/libs/DiamondLavaLure-1.0.0.jar`.

## Config
`plugins/DiamondLavaLure/config.yml` : rayon, durée de l'appât, vitesse, saut.

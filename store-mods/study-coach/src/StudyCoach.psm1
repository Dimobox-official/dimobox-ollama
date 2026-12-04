function Initialize-DimoboxPlugin($Api) {
    $Api.Commands['study-hint'] = [pscustomobject]@{
        Title='Study Coach'; Description='/study-hint math | physics | language'
        Handler={
            param([string]$Text)
            switch -Regex ($Text.Trim()) {
                '^(math|математика)$' {
                    "1. Выпиши данные и обозначь неизвестное."+[Environment]::NewLine+
                    "2. Запиши связь между величинами. Для квадратной функции начни с вершины x = -b/(2a)."+[Environment]::NewLine+
                    "3. Подставь ответ в исходное условие и проверь его."
                    break
                }
                '^(physics|физика)$' {
                    "1. Сделай схему и запиши величины с единицами СИ."+[Environment]::NewLine+
                    "2. Определи подходящий закон и вырази неизвестное символами."+[Environment]::NewLine+
                    "3. Подставь числа, проверь размерность и порядок результата."
                    break
                }
                '^(language|русский)$' {
                    "1. Найди грамматическую основу."+[Environment]::NewLine+
                    "2. Задай вопрос от главного слова к зависимому."+[Environment]::NewLine+
                    "3. Проверь знаки препинания и объясни правило."
                    break
                }
                default { 'Usage: /study-hint math | physics | language. Предметы: математика, физика, русский.' }
            }
        }
    }
}
Export-ModuleMember -Function Initialize-DimoboxPlugin

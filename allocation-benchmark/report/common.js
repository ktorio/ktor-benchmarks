export function displaySite(sites, item) {
    const site = sites.append("div")
        .attr("class", "site")
        .attr("data-expand", "false")

    const stackTrace = item.stackTrace.split(", ")

    const siteElem = site.append("div")
        .attr("class", "header")
    siteElem.append("div").attr("class", "chevron")
    siteElem.append("span")
        .style("font-weight", "bold")
        .text(`${item.totalSize} (${item.totalCount})`)
    siteElem.append("span")
        .text(stackTrace[1].split(" ")[0])
    siteElem.on("click", () => {
        site.attr("data-expand", site.attr("data-expand") === "false")
    })

    const stack = site.append("ul")
        .attr("class", "stacktrace")
        .style("list-style-type", "none")

    stackTrace.forEach((stackItem) => {
        const li = stack.append("li")
        const [file, fun] = stackItem.split(" ")
        li.append("span").attr("class", "file").text(file)
        li.append("span").attr("class", "fun").text(fun)
    })
}

function normalizeAllocationData(data) {
    Object.values(data).forEach(location => {
        location.locationSize ??= 0
        Object.values(location.instanceIndex).forEach(instance => {
            instance.totalSize ??= 0
            Object.values(instance.sites).forEach(site => {
                site.totalCount ??= 0
                site.totalSize ??= 0
            })
        })
    })
    return data
}

function reportValues(reports, name) {
    return [...new Set(reports.map(report => report[name]))].sort()
}

export async function setupRenderControls(drawAllocations) {
    const controls = document.getElementById("controls")
    const info = document.getElementById("info")
    const groups = Array.from(document.getElementById("benchmark-control").querySelectorAll("input"))
    controls.hidden = true
    info.innerText = "Loading reports"
    const reportsByGroup = await d3.json("/reports").then(index => {
        if (!index || typeof index !== "object" || Array.isArray(index) ||
            !Object.values(index).every(Array.isArray)) throw new Error("Invalid report index")
        return index
    }).catch(() => null)
    const availableGroups = groups.map(input => input.value).filter(group => reportsByGroup?.[group]?.length)
    if (!availableGroups.length) {
        drawAllocations({})
        info.innerText = reportsByGroup ? "No reports available" : "Unable to load report index"
        return
    }
    const snapshots = reportValues(availableGroups.flatMap(group => reportsByGroup[group]), "snapshot")

    const labels = {
        protocol: {http1: "HTTP/1.1", http2: "HTTP/2"},
        snapshot: Object.fromEntries(snapshots.map(snapshot => [snapshot,
            snapshot === "/build/allocations" ? "Local" : snapshot.slice("/allocations/".length)]))
    }
    const reportFields = [["protocol", "protocol"], ["test", "scenario"], ["engine", "engine"]]
    const selection = {benchmark: groups.find(input => input.checked)?.value}
    const fields = {}
    let request = 0

    for (const name of ["benchmark", "protocol", "test", "engine", "snapshot"]) {
        const field = document.getElementById(`${name}-control`)
        fields[name] = {field, options: field.querySelector("div")}
    }

    const setOptions = (name, available) => {
        const {field, options: container} = fields[name]
        field.hidden = (name === "protocol" || name === "engine") && available.length <= 1
        if (name !== "benchmark") {
            container.replaceChildren()
            available.forEach((value, index) => {
                const input = document.createElement("input")
                input.type = "radio"
                input.name = name
                input.id = `${name}-${index}`
                input.value = value
                const label = document.createElement("label")
                label.htmlFor = input.id
                label.textContent = labels[name]?.[value] ?? value
                container.append(input, label)
            })
        }
        const inputs = Array.from(container.querySelectorAll("input"))
        const optionLabels = container.querySelectorAll("label")
        if (!available.includes(selection[name])) {
            selection[name] = inputs.find(input => available.includes(input.value)).value
        }
        inputs.forEach((input, index) => {
            input.hidden = !available.includes(input.value)
            optionLabels[index].hidden = input.hidden
            input.checked = input.value === selection[name]
            input.onchange = () => {
                selection[name] = input.value
                render()
            }
        })
    }

    const render = async () => {
        const currentRequest = ++request
        // Choices use the union across snapshots so missing comparisons remain selectable.
        setOptions("benchmark", availableGroups)
        let candidates = reportsByGroup[selection.benchmark]
        for (const [name, property] of reportFields) {
            setOptions(name, reportValues(candidates, property))
            candidates = candidates.filter(report => report[property] === selection[name])
        }
        setOptions("snapshot", snapshots)

        const selected = candidates.find(report => report.snapshot === selection.snapshot)
        const {path, snapshot} = candidates[0]
        const reportPath = selected?.path ?? selection.snapshot + path.slice(snapshot.length)
        const missing = `No report available for ${reportPath}`
        drawAllocations({})
        info.innerText = missing
        if (!selected) return

        info.innerText = `Loading ${reportPath}`
        const data = await d3.json(reportPath)
            .then(result => normalizeAllocationData(result.data))
            .catch(() => null)
        if (currentRequest !== request) return
        drawAllocations(data ?? {})
        info.innerText = data ? "" : missing
    }

    controls.hidden = false
    await render()
}

import { sendGlobalCommandWithPayload } from './events.js';
import { applyUiConfig, getUiState } from './ui.js';

export const visualizationsConfig = [];
const STORAGE_KEY = 'flash_mas_visualizations';
const MAX_GRAPH_NODES = 150;
const MAX_GRAPH_LINKS = 300;
const MAX_LINE_SERIES = Infinity;
const RENDER_INTERVAL_MS = 100;

const dirtyVisualizations = new Set();
const visualizationsById = new Map();
let renderScheduled = false;
let lastRenderAt = 0;

function serializeVisualizations() {
    return visualizationsConfig.map(viz => {
        const copy = { ...viz };
        delete copy.chartInstance;
        delete copy.agentDataMap;
        delete copy.agentLinksMap;
        delete copy.barCounts;
        delete copy.lastHeatmapCategoriesX;
        delete copy.lastHeatmapCategoriesY;
        delete copy.heatmapMinX;
        delete copy.heatmapMaxX;
        delete copy.heatmapMinY;
        delete copy.heatmapMaxY;
        delete copy.barCategories;
        delete copy.aggHistory;
        return copy;
    });
}

export function saveConfig() {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(serializeVisualizations()));
}

function subscribeVisualization(viz) {
    let metricName = viz.xAxisProperty || '';
    if (viz.type === 'scatter' || viz.type === 'heatmap') {
        metricName = `${viz.xAxisProperty},${viz.yAxisProperty}`;
        if (viz.type === 'heatmap' && viz.zAxisProperty) {
            metricName += `,${viz.zAxisProperty}`;
        }
    }
    sendGlobalCommandWithPayload("deployment", {
        command: "SUBSCRIBE_METRICS",
        category: viz.targetCategory,
        metric: metricName,
        vizId: viz.id,
        vizType: viz.type,
        xProp: viz.xAxisProperty || '',
        yProp: viz.yAxisProperty || '',
        zProp: viz.zAxisProperty || ''
    });
}

function clearVisualizations() {
    const dashboard = document.getElementById('viz-dashboard');
    visualizationsConfig.forEach(viz => {
        if (viz.chartInstance) {
            viz.chartInstance.dispose();
            viz.chartInstance = null;
        }
    });
    visualizationsConfig.length = 0;
    visualizationsById.clear();
    dirtyVisualizations.clear();
    if (dashboard) dashboard.innerHTML = '';
    sendGlobalCommandWithPayload("deployment", { command: "UNSUBSCRIBE_VIZ", vizId: "*" });
}

export function applyVisualizationsConfig(vizList) {
    const dashboard = document.getElementById('viz-dashboard');
    if (!dashboard || !Array.isArray(vizList)) return;

    clearVisualizations();

    vizList.forEach((rawViz, index) => {
        const viz = {
            ...rawViz,
            id: rawViz.id || `viz_${Date.now()}_${index}`,
            widthClass: rawViz.widthClass || 'w-100',
            heightClass: rawViz.heightClass || 'h-1',
            chartInstance: null,
            agentDataMap: new Map(),
        };
        visualizationsConfig.push(viz);
        createVisualizationWidget(viz, dashboard);
        subscribeVisualization(viz);
    });

    saveConfig();
}

/**
 * Applies either the extended full UI config ({ ui, visualizations }) or a legacy plot array.
 */
export function applyFullConfig(parsedConfig) {
    if (!parsedConfig) return;

    if (Array.isArray(parsedConfig)) {
        applyVisualizationsConfig(parsedConfig);
        return;
    }

    if (typeof parsedConfig === 'object') {
        if (parsedConfig.ui) {
            applyUiConfig(parsedConfig.ui);
        }
        if (Array.isArray(parsedConfig.visualizations)) {
            applyVisualizationsConfig(parsedConfig.visualizations);
        }
    }
}

function loadConfig() {
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved) {
        try { return JSON.parse(saved); }
        catch (e) { console.error("Failed to parse saved configs", e); }
    }
    return [];
}

export function initVisualizations() {
    const dashboard = document.getElementById('viz-dashboard');
    if (!dashboard) return;

    const loadedConfig = loadConfig();
    if (loadedConfig && loadedConfig.length > 0) {
        visualizationsConfig.push(...loadedConfig);

        visualizationsConfig.forEach(viz => {
            createVisualizationWidget(viz, dashboard);
            subscribeVisualization(viz);
        });
    }

    const headerControls = document.getElementById('viz-header-controls');
    if (headerControls && !document.getElementById('btn-clear-dash')) {
        const btnClear = document.createElement('button');
        btnClear.id = 'btn-clear-dash';
        btnClear.innerText = "Clear Dashboard";
        btnClear.style = "background:#f44336; color:white; border:none; padding:5px 15px; border-radius:4px; cursor:pointer; font-weight:bold; font-size:0.9rem; margin-right:10px;";
        btnClear.onclick = (e) => {
            e.preventDefault();
            if (confirm("Are you sure you want to delete all visualizations?")) {
                localStorage.removeItem(STORAGE_KEY);
                clearVisualizations();
            }
        };

        const btnExport = document.createElement('button');
        btnExport.id = 'btn-export-yaml';
        btnExport.innerText = "Export YAML";
        btnExport.style = "background:#ff9800; color:white; border:none; padding:5px 15px; border-radius:4px; cursor:pointer; font-weight:bold; font-size:0.9rem; margin-right:10px;";
        btnExport.onclick = (e) => {
            e.preventDefault();
            const fullConfig = {
                ui: getUiState(),
                visualizations: serializeVisualizations(),
            };
            const yamlStr = jsyaml.dump(fullConfig);
            const blob = new Blob([yamlStr], { type: 'text/yaml' });
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = 'ui_config.yml';
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            URL.revokeObjectURL(url);
        };

        const btnImport = document.createElement('button');
        btnImport.id = 'btn-import-yaml';
        btnImport.innerText = "Import YAML";
        btnImport.style = "background:#2196F3; color:white; border:none; padding:5px 15px; border-radius:4px; cursor:pointer; font-weight:bold; font-size:0.9rem; margin-right:10px;";
        btnImport.onclick = (e) => {
            e.preventDefault();
            document.getElementById('import-yaml-file').click();
        };

        const btnAdd = document.getElementById('btn-open-viz-modal');
        if (btnAdd) {
            headerControls.insertBefore(btnClear, btnAdd);
            headerControls.insertBefore(btnExport, btnAdd);
            headerControls.insertBefore(btnImport, btnAdd);
        }
    }

    const fileInput = document.getElementById('import-yaml-file');
    if (fileInput) {
        fileInput.onchange = (e) => {
            const file = e.target.files[0];
            if (!file) return;
            const reader = new FileReader();
            reader.onload = (ev) => {
                try {
                    const parsedConfig = jsyaml.load(ev.target.result);
                    if (Array.isArray(parsedConfig) || (parsedConfig && typeof parsedConfig === 'object')) {
                        applyFullConfig(parsedConfig);
                    } else {
                        alert("Invalid YAML configuration format.");
                    }
                } catch (err) {
                    alert("Error parsing YAML file: " + err.message);
                }
            };
            reader.readAsText(file);
            e.target.value = '';
        };
    }

    window.addEventListener('resize', () => {
        visualizationsConfig.forEach(viz => {
            if (viz.chartInstance) viz.chartInstance.resize();
        });
    });

    dashboard.addEventListener('dragover', e => {
        e.preventDefault();
        const draggingCard = document.querySelector('.dragging');
        const targetCard = e.target.closest('.viz-card');

        if (draggingCard && targetCard && draggingCard !== targetCard) {
            const box = targetCard.getBoundingClientRect();
            const isBefore = (e.clientX - box.left) < box.width / 2;

            if (isBefore) {
                targetCard.parentNode.insertBefore(draggingCard, targetCard);
            } else {
                targetCard.parentNode.insertBefore(draggingCard, targetCard.nextSibling);
            }
        }
    });

    dashboard.addEventListener('drop', e => {
        e.preventDefault();
        const newOrderIds = Array.from(dashboard.querySelectorAll('.viz-card')).map(card => card.dataset.id);
        visualizationsConfig.sort((a, b) => newOrderIds.indexOf(a.id) - newOrderIds.indexOf(b.id));
        saveConfig();
        visualizationsConfig.forEach(v => { if (v.chartInstance) v.chartInstance.resize(); });
    });

    setupVizModal();
}

export function createVisualizationWidget(viz, containerElement) {
    if (!containerElement) {
        containerElement = document.getElementById('viz-dashboard');
    }

    viz.agentDataMap = new Map();
    viz.barCounts = new Map();
    visualizationsById.set(viz.id, viz);

    const card = document.createElement('div');
    card.className = `viz-card ${viz.widthClass || 'w-100'} ${viz.heightClass || 'h-1'}`;
    card.setAttribute('draggable', 'true');
    card.dataset.id = viz.id;

    card.innerHTML = `
        <div class="viz-card-header">
            <h3>${viz.title} <span style="font-size:0.7em; color:#888; font-weight:normal;">(${viz.targetCategory})</span> <span id="viz-meta-${viz.id}" style="font-size:0.65em; color:#1976d2; font-weight:normal;"></span></h3>
            <div class="viz-controls">
                <select class="resize-w" title="Width">
                    <option value="w-25" ${viz.widthClass === 'w-25' ? 'selected' : ''}>25%</option>
                    <option value="w-33" ${viz.widthClass === 'w-33' ? 'selected' : ''}>33%</option>
                    <option value="w-50" ${viz.widthClass === 'w-50' ? 'selected' : ''}>50%</option>
                    <option value="w-66" ${viz.widthClass === 'w-66' ? 'selected' : ''}>66%</option>
                    <option value="w-75" ${viz.widthClass === 'w-75' ? 'selected' : ''}>75%</option>
                    <option value="w-100" ${viz.widthClass === 'w-100' ? 'selected' : ''}>100%</option>
                </select>
                <select class="resize-h" title="Height">
                    <option value="h-1" ${viz.heightClass === 'h-1' ? 'selected' : ''}>1x</option>
                    <option value="h-2" ${viz.heightClass === 'h-2' ? 'selected' : ''}>2x</option>
                    <option value="h-3" ${viz.heightClass === 'h-3' ? 'selected' : ''}>3x</option>
                </select>
                <button class="remove-viz" title="Remove Plot">X</button>
            </div>
        </div>
        <div id="viz-canvas-${viz.id}" class="viz-canvas"></div>
    `;
    containerElement.appendChild(card);

    card.addEventListener('dragstart', (e) => {
        e.dataTransfer.setData('text/plain', viz.id);
        setTimeout(() => card.classList.add('dragging'), 0);
    });
    card.addEventListener('dragend', () => {
        card.classList.remove('dragging');
    });

    card.querySelector('.resize-w').addEventListener('change', (e) => {
        card.classList.remove('w-25', 'w-33', 'w-50', 'w-66', 'w-75', 'w-100');
        card.classList.add(e.target.value);
        viz.widthClass = e.target.value;
        saveConfig();
        if (viz.chartInstance) viz.chartInstance.resize();
    });
    card.querySelector('.resize-h').addEventListener('change', (e) => {
        card.classList.remove('h-1', 'h-2', 'h-3');
        card.classList.add(e.target.value);
        viz.heightClass = e.target.value;
        saveConfig();
        if (viz.chartInstance) viz.chartInstance.resize();
    });
    card.querySelector('.remove-viz').addEventListener('click', () => {
        if (confirm("Remove this plot?")) {
            const idx = visualizationsConfig.findIndex(v => v.id === viz.id);
            if (idx > -1) visualizationsConfig.splice(idx, 1);
            visualizationsById.delete(viz.id);
            dirtyVisualizations.delete(viz.id);
            if (viz.chartInstance) {
                viz.chartInstance.dispose();
                viz.chartInstance = null;
            }
            card.remove();
            saveConfig();
            sendGlobalCommandWithPayload("deployment", { command: "UNSUBSCRIBE_VIZ", vizId: viz.id });
        }
    });

    const chartDom = document.getElementById(`viz-canvas-${viz.id}`);
    const myChart = echarts.init(chartDom);
    viz.chartInstance = myChart;

    let option = {};

    if (viz.type === 'scatter') {
        option = {
            animation: false,
            tooltip: {
                trigger: 'item',
                formatter: function (params) {
                    const v = params.value;
                    if (Array.isArray(v)) {
                        return v.length >= 3
                            ? `Agent: ${v[2]}<br/>X: ${v[0]}<br/>Y: ${v[1]}`
                            : `X: ${v[0]}<br/>Y: ${v[1]}`;
                    }
                    return '';
                }
            },
            toolbox: { feature: { dataZoom: {}, restore: {}, saveAsImage: {} } },
            dataZoom: [
                { type: 'inside', xAxisIndex: 0, filterMode: 'none' },
                { type: 'inside', yAxisIndex: 0, filterMode: 'none' }
            ],
            xAxis: { type: 'value', name: viz.xAxisProperty || 'X', splitLine: { show: false } },
            yAxis: { type: 'value', name: viz.yAxisProperty || 'Y', splitLine: { show: false } },
            series: []
        };
    } else if (viz.type === 'heatmap') {
        viz.heatmapMinX = Infinity;
        viz.heatmapMaxX = -Infinity;
        viz.heatmapMinY = Infinity;
        viz.heatmapMaxY = -Infinity;

        option = {
            animation: false,
            tooltip: {
                position: 'top',
                formatter: function (params) {
                    const xLabel = viz.lastHeatmapCategoriesX ? viz.lastHeatmapCategoriesX[params.value[0]] : params.value[0];
                    const yLabel = viz.lastHeatmapCategoriesY ? viz.lastHeatmapCategoriesY[params.value[1]] : params.value[1];
                    const z = Number(params.value[2]).toFixed(2);
                    return `Cell: (${xLabel}, ${yLabel})<br/>${viz.zAxisProperty || 'Value'}: ${z}`;
                }
            },
            toolbox: { feature: { dataZoom: {}, restore: {}, saveAsImage: {} } },
            grid: { left: '10%', right: '15%', bottom: '15%', containLabel: true },
            xAxis: { type: 'category', data: [], name: viz.xAxisProperty || 'X', splitArea: { show: false } },
            yAxis: { type: 'category', data: [], name: viz.yAxisProperty || 'Y', splitArea: { show: false } },
            visualMap: {
                min: 0,
                max: 100,
                calculable: true,
                orient: 'vertical',
                right: '2%',
                top: 'center',
                inRange: {
                    color: ['#313695', '#4575b4', '#74add1', '#abd9e9', '#e0f3f8',
                        '#ffffbf', '#fee090', '#fdae61', '#f46d43', '#d73027', '#a50026']
                }
            },
            series: [{
                name: viz.title || 'Heatmap',
                type: 'heatmap',
                progressive: 0,
                data: [],
                label: { show: false }
            }]
        };
    } else if (viz.type === 'line') {
        viz.aggHistory = { mean: [], min: [], max: [] };
        option = {
            animation: false,
            tooltip: { trigger: 'axis' },
            toolbox: { feature: { dataZoom: {}, restore: {} } },
            xAxis: { type: 'category', data: Array.from({ length: 50 }, (_, i) => i) },
            yAxis: { type: 'value', name: viz.xAxisProperty || 'Metric' },
            series: []
        };
    } else if (viz.type === 'bar') {
        option = {
            animation: false,
            tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
            xAxis: { type: 'category', data: [] },
            yAxis: { type: 'value', name: 'Count' },
            series: [{ type: 'bar', data: [], itemStyle: { color: '#03a9f4' } }]
        };
    } else if (viz.type === 'graph') {
        option = {
            animation: false,
            tooltip: { formatter: '{b}' },
            toolbox: { feature: { restore: {}, saveAsImage: {} } },
            series: [{
                type: 'graph',
                layout: 'none',
                roam: true,
                label: { show: false },
                data: [],
                links: []
            }]
        };
        viz.agentLinksMap = new Map();
    }

    myChart.setOption(option);
}

export function handleIncomingMetric(agentName, metricData, deferRender = false) {
    if (!metricData) return;

    for (let i = 0; i < visualizationsConfig.length; i++) {
        const viz = visualizationsConfig[i];
        if (viz.targetCategory && !agentName.startsWith(viz.targetCategory))
            continue;

        if (viz.type === 'scatter') {
            const xVal = Number(metricData[viz.xAxisProperty]);
            const yVal = Number(metricData[viz.yAxisProperty]);

            if (!Number.isNaN(xVal) && !Number.isNaN(yVal)) {
                viz.agentDataMap.set(agentName, {
                    x: xVal,
                    y: yVal,
                    name: agentName,
                    color: metricData['color'] || '#6200ea'
                });
                dirtyVisualizations.add(viz.id);
            }
        } else if (viz.type === 'heatmap') {
            const xVal = Number(metricData[viz.xAxisProperty]);
            const yVal = Number(metricData[viz.yAxisProperty]);
            const zVal = viz.zAxisProperty ? Number(metricData[viz.zAxisProperty]) : 1;

            if (!Number.isNaN(xVal) && !Number.isNaN(yVal) && !Number.isNaN(zVal)) {
                viz.agentDataMap.set(agentName, {
                    name: agentName,
                    value: [Math.round(xVal), Math.round(yVal), zVal]
                });
                dirtyVisualizations.add(viz.id);
            }
        } else if (viz.type === 'graph') {
            const targets = metricData[viz.xAxisProperty];
            if (targets !== undefined) {
                const agentColor = metricData['color'];
                const itemStyle = agentColor ? { color: agentColor } : { color: '#03a9f4' };

                let node = viz.agentDataMap.get(agentName);
                let graphChanged = false;
                if (!node) {
                    if (viz.agentDataMap.size >= MAX_GRAPH_NODES) continue;
                    const nodeIndex = viz.agentDataMap.size;
                    node = {
                        name: agentName,
                        symbolSize: 15,
                        itemStyle: itemStyle,
                        x: 40 + (nodeIndex % 15) * 70,
                        y: 40 + Math.floor(nodeIndex / 15) * 55
                    };
                    viz.agentDataMap.set(agentName, node);
                    graphChanged = true;
                } else {
                    if (node.itemStyle.color !== itemStyle.color) {
                        node.itemStyle = itemStyle;
                        graphChanged = true;
                    }
                }

                let targetArray = [];
                if (Array.isArray(targets)) {
                    targetArray = targets;
                } else if (typeof targets === 'string') {
                    try {
                        targetArray = JSON.parse(targets);
                        if (!Array.isArray(targetArray)) targetArray = [targets];
                    } catch (e) {
                        let cleaned = targets.trim();
                        if (cleaned.startsWith('[') && cleaned.endsWith(']')) {
                            cleaned = cleaned.substring(1, cleaned.length - 1);
                        }
                        targetArray = cleaned ? cleaned.split(',').map(s => s.trim()) : [];
                    }
                }

                const agentLinks = [];
                for (let j = 0; j < targetArray.length; j++) {
                    const target = targetArray[j];
                    if (!viz.agentDataMap.has(target)) {
                        if (viz.agentDataMap.size >= MAX_GRAPH_NODES) continue;
                        const nodeIndex = viz.agentDataMap.size;
                        viz.agentDataMap.set(target, {
                            name: target,
                            symbolSize: 15,
                            itemStyle: { color: '#03a9f4' },
                            x: 40 + (nodeIndex % 15) * 70,
                            y: 40 + Math.floor(nodeIndex / 15) * 55
                        });
                    }
                    if (agentLinks.length < MAX_GRAPH_LINKS) {
                        agentLinks.push({ source: agentName, target: target });
                    }
                }

                const previousLinks = viz.agentLinksMap.get(agentName);
                if (!previousLinks || previousLinks.length !== agentLinks.length ||
                    previousLinks.some((link, index) =>
                        link.source !== agentLinks[index].source || link.target !== agentLinks[index].target)) {
                    viz.agentLinksMap.set(agentName, agentLinks);
                    graphChanged = true;
                }
                if (graphChanged) dirtyVisualizations.add(viz.id);
            }
        } else if (viz.type === 'bar') {
            const val = metricData[viz.xAxisProperty];
            if (val !== undefined) {
                const strVal = String(val);
                const previousValue = viz.agentDataMap.get(agentName);
                if (previousValue !== strVal) {
                    if (previousValue !== undefined) {
                        viz.barCounts.set(previousValue, Math.max(0, (viz.barCounts.get(previousValue) || 1) - 1));
                    }
                    viz.barCounts.set(strVal, (viz.barCounts.get(strVal) || 0) + 1);
                }
                viz.agentDataMap.set(agentName, strVal);
                if (!viz.barCategories) viz.barCategories = [];
                if (!viz.barCategories.includes(strVal)) {
                    viz.barCategories.push(strVal);
                    viz.barCategories.sort((a, b) => a.localeCompare(b, undefined, { numeric: true }));
                }
                dirtyVisualizations.add(viz.id);
            }
        } else if (viz.type === 'line') {
            const val = metricData[viz.xAxisProperty];
            if (val !== undefined) {
                let history = viz.agentDataMap.get(agentName);
                if (!history) {
                    if (viz.agentDataMap.size >= MAX_LINE_SERIES) continue;
                    history = [];
                    viz.agentDataMap.set(agentName, history);
                }
                const numVal = Number(val);
                history.push(Number.isNaN(numVal) ? 0 : numVal);
                if (history.length > 50) history.shift();
                dirtyVisualizations.add(viz.id);
            }
        }
    }

    if (!deferRender && dirtyVisualizations.size > 0) {
        scheduleRender();
    }
}

/**
 * Handles a compact per-agent metric batch sent by WebEntity in small/medium-scale mode.
 */
export function handleCompactMetricBatch(batch) {
    if (!batch) return;
    for (const agentName in batch) {
        handleIncomingMetric(agentName, batch[agentName], true);
    }
    if (dirtyVisualizations.size > 0) {
        scheduleRender();
    }
}

/**
 * Handles server-aggregated and uniformly sampled plot payloads sent by WebEntity
 * when agent counts exceed HIGH_SCALE_THRESHOLD.
 */
export function handleAggregatedMetricBatch(payload) {
    if (!payload || !payload.plots) return;

    for (const [vizId, data] of Object.entries(payload.plots)) {
        const viz = visualizationsById.get(vizId);
        if (!viz || !viz.chartInstance) continue;

        const metaEl = document.getElementById(`viz-meta-${vizId}`);

        if (data.type === 'scatter' && data.series) {
            const series = [];
            const symbolSize = data.shown > 4000 ? 3 : 5;
            for (const [color, flatCoords] of Object.entries(data.series)) {
                const pts = new Array(flatCoords.length / 2);
                for (let i = 0, p = 0; i < flatCoords.length; i += 2, p++) {
                    pts[p] = [flatCoords[i], flatCoords[i + 1]];
                }
                series.push({
                    type: 'scatter',
                    large: true,
                    largeThreshold: 500,
                    progressive: 0,
                    symbolSize: symbolSize,
                    itemStyle: { color: color },
                    data: pts
                });
            }
            if (metaEl) metaEl.textContent = `[${data.shown.toLocaleString()} / ${data.total.toLocaleString()} sampled]`;
            viz.chartInstance.setOption({ series: series }, { replaceMerge: ['series'], lazyUpdate: true });
        }
        else if (data.type === 'bar' && data.counts) {
            const categories = Object.keys(data.counts).sort((a, b) => a.localeCompare(b, undefined, { numeric: true }));
            const values = categories.map(c => data.counts[c]);
            if (metaEl) metaEl.textContent = `[${data.total.toLocaleString()} agents]`;
            viz.chartInstance.setOption({
                xAxis: { data: categories },
                series: [{ data: values }]
            }, { lazyUpdate: true });
        }
        else if (data.type === 'heatmap') {
            viz.lastHeatmapCategoriesX = data.categoriesX || [];
            viz.lastHeatmapCategoriesY = data.categoriesY || [];
            if (metaEl) metaEl.textContent = `[${data.total.toLocaleString()} agents]`;
            viz.chartInstance.setOption({
                xAxis: { data: viz.lastHeatmapCategoriesX },
                yAxis: { data: viz.lastHeatmapCategoriesY },
                visualMap: { min: data.minVal ?? 0, max: data.maxVal ?? 100 },
                series: [{ data: data.cells || [] }]
            }, { replaceMerge: ['xAxis', 'yAxis'], lazyUpdate: true });
        }
        else if (data.type === 'line' && data.mean !== undefined) {
            if (!viz.aggHistory) viz.aggHistory = { mean: [], min: [], max: [] };
            viz.aggHistory.mean.push(data.mean);
            viz.aggHistory.min.push(data.min);
            viz.aggHistory.max.push(data.max);
            if (viz.aggHistory.mean.length > 50) {
                viz.aggHistory.mean.shift();
                viz.aggHistory.min.shift();
                viz.aggHistory.max.shift();
            }
            if (metaEl) metaEl.textContent = `[${data.total.toLocaleString()} agents — mean/min/max]`;
            viz.chartInstance.setOption({
                series: [
                    { name: 'Mean', type: 'line', showSymbol: false, data: viz.aggHistory.mean, itemStyle: { color: '#2196F3' } },
                    { name: 'Max', type: 'line', showSymbol: false, data: viz.aggHistory.max, lineStyle: { type: 'dashed', width: 1 }, itemStyle: { color: '#4CAF50' } },
                    { name: 'Min', type: 'line', showSymbol: false, data: viz.aggHistory.min, lineStyle: { type: 'dashed', width: 1 }, itemStyle: { color: '#F44336' } }
                ]
            }, { replaceMerge: ['series'], lazyUpdate: true });
        }
    }
}

function scheduleRender() {
    if (renderScheduled) return;
    renderScheduled = true;
    requestAnimationFrame(renderDirtyVisualizations);
}

function renderDirtyVisualizations(timestamp) {
    renderScheduled = false;
    if (dirtyVisualizations.size === 0) return;
    if (timestamp - lastRenderAt < RENDER_INTERVAL_MS) {
        scheduleRender();
        return;
    }
    lastRenderAt = timestamp;

    dirtyVisualizations.forEach(vizId => {
        const viz = visualizationsById.get(vizId);
        if (!viz || !viz.chartInstance) return;

        if (viz.type === 'scatter') {
            const byColor = new Map();
            const total = viz.agentDataMap.size;
            const includeName = total <= 2000;
            viz.agentDataMap.forEach(pt => {
                let arr = byColor.get(pt.color);
                if (!arr) {
                    arr = [];
                    byColor.set(pt.color, arr);
                }
                arr.push(includeName ? [pt.x, pt.y, pt.name] : [pt.x, pt.y]);
            });

            const symbolSize = total > 5000 ? 3 : (total > 1000 ? 5 : 8);
            const series = [];
            byColor.forEach((data, color) => {
                series.push({
                    type: 'scatter',
                    large: true,
                    largeThreshold: 500,
                    progressive: 0,
                    symbolSize: symbolSize,
                    itemStyle: { color: color },
                    data: data
                });
            });
            viz.chartInstance.setOption({ series: series }, { replaceMerge: ['series'], lazyUpdate: true });
        }
        else if (viz.type === 'heatmap') {
            let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
            viz.agentDataMap.forEach(d => {
                if (d.value[0] < minX) minX = d.value[0];
                if (d.value[0] > maxX) maxX = d.value[0];
                if (d.value[1] < minY) minY = d.value[1];
                if (d.value[1] > maxY) maxY = d.value[1];
            });

            minX = minX === Infinity ? 0 : minX;
            maxX = maxX === -Infinity ? 10 : maxX;
            minY = minY === Infinity ? 0 : minY;
            maxY = maxY === -Infinity ? 10 : maxY;

            const cellSum = new Map();
            const cellCnt = new Map();
            viz.agentDataMap.forEach(d => {
                const bx = d.value[0] - minX;
                const by = d.value[1] - minY;
                const key = `${bx},${by}`;
                cellSum.set(key, (cellSum.get(key) || 0) + d.value[2]);
                cellCnt.set(key, (cellCnt.get(key) || 0) + 1);
            });

            const categoriesX = [];
            for (let i = minX; i <= maxX; i++) categoriesX.push(String(i));
            const categoriesY = [];
            for (let i = minY; i <= maxY; i++) categoriesY.push(String(i));
            viz.lastHeatmapCategoriesX = categoriesX;
            viz.lastHeatmapCategoriesY = categoriesY;

            const dataWithIndices = [];
            cellSum.forEach((sum, key) => {
                const [bx, by] = key.split(',').map(Number);
                dataWithIndices.push([bx, by, sum / cellCnt.get(key)]);
            });

            viz.chartInstance.setOption({
                xAxis: { data: categoriesX },
                yAxis: { data: categoriesY },
                series: [{ data: dataWithIndices }]
            }, { replaceMerge: ['xAxis', 'yAxis'], lazyUpdate: true });
        }
        else if (viz.type === 'graph') {
            const allLinks = [];
            viz.agentLinksMap.forEach(links => {
                for (let k = 0; k < links.length; k++) {
                    if (allLinks.length >= MAX_GRAPH_LINKS) return;
                    allLinks.push(links[k]);
                }
            });
            viz.chartInstance.setOption({
                series: [{ data: Array.from(viz.agentDataMap.values()), links: allLinks }]
            }, { lazyUpdate: true });
        }
        else if (viz.type === 'bar') {
            if (!viz.barCategories) viz.barCategories = [];
            viz.chartInstance.setOption({
                xAxis: { data: viz.barCategories },
                series: [{ data: viz.barCategories.map(c => viz.barCounts.get(c) || 0) }]
            }, { lazyUpdate: true });
        }
        else if (viz.type === 'line') {
            const series = [];
            let seriesCount = 0;
            viz.agentDataMap.forEach((hist, agent) => {
                if (seriesCount >= MAX_LINE_SERIES) return;
                series.push({
                    id: agent,
                    name: agent,
                    type: 'line',
                    smooth: false,
                    showSymbol: false,
                    data: hist
                });
                seriesCount++;
            });
            viz.chartInstance.setOption({ series: series }, { replaceMerge: ['series'], lazyUpdate: true });
        }
    });

    dirtyVisualizations.clear();
}

export function setupVizModal() {
    const modal = document.getElementById('viz-modal');
    const btnOpen = document.getElementById('btn-open-viz-modal');
    const spanClose = document.getElementsByClassName('viz-modal-close')[0];
    const btnSave = document.getElementById('btn-save-viz');

    if (!modal || !btnOpen || !spanClose || !btnSave) return;

    btnOpen.onclick = (e) => { e.preventDefault(); modal.style.display = 'block'; };
    spanClose.onclick = () => { modal.style.display = 'none'; };
    window.onclick = (event) => { if (event.target === modal) modal.style.display = 'none'; };

    btnSave.onclick = () => {
        const title = document.getElementById('viz-title').value;
        const type = document.getElementById('viz-type').value;
        const category = document.getElementById('viz-category').value;
        const xaxis = document.getElementById('viz-xaxis').value;
        const yaxis = document.getElementById('viz-yaxis').value;
        const zaxis = document.getElementById('viz-zaxis') ? document.getElementById('viz-zaxis').value : '';
        const widthCls = document.getElementById('viz-width').value;
        const heightCls = document.getElementById('viz-height').value;

        if (!title || !category) {
            alert("Title and Target Category are required!");
            return;
        }

        const newVizConfig = {
            id: 'viz_' + Date.now(),
            title: title,
            type: type,
            targetCategory: category,
            xAxisProperty: xaxis,
            yAxisProperty: yaxis,
            zAxisProperty: zaxis,
            widthClass: widthCls,
            heightClass: heightCls,
            chartInstance: null,
            agentDataMap: new Map()
        };

        visualizationsConfig.push(newVizConfig);
        saveConfig();
        createVisualizationWidget(newVizConfig);
        subscribeVisualization(newVizConfig);

        modal.style.display = 'none';

        document.getElementById('viz-title').value = '';
        document.getElementById('viz-category').value = '';
        document.getElementById('viz-xaxis').value = '';
        document.getElementById('viz-yaxis').value = '';
        if (document.getElementById('viz-zaxis')) document.getElementById('viz-zaxis').value = '';
    };
}

export function removeAgentFromVisualizations(agentName) {
    visualizationsConfig.forEach(viz => {
        let changed = false;
        const previousValue = viz.agentDataMap && viz.agentDataMap.get(agentName);

        if (viz.agentDataMap && viz.agentDataMap.has(agentName)) {
            viz.agentDataMap.delete(agentName);
            changed = true;
        }

        if (viz.agentLinksMap) {
            if (viz.agentLinksMap.has(agentName)) {
                viz.agentLinksMap.delete(agentName);
                changed = true;
            }
            viz.agentLinksMap.forEach((links, source) => {
                const newLinks = links.filter(l => l.target !== agentName);
                if (newLinks.length !== links.length) {
                    viz.agentLinksMap.set(source, newLinks);
                    changed = true;
                }
            });
        }

        if (changed) {
            if (viz.type === 'bar' && previousValue !== undefined) {
                viz.barCounts.set(previousValue, Math.max(0, (viz.barCounts.get(previousValue) || 1) - 1));
            }
            dirtyVisualizations.add(viz.id);
            scheduleRender();
        }
    });
}
